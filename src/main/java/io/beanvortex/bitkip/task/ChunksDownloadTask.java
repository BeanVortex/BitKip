package io.beanvortex.bitkip.task;

import io.beanvortex.bitkip.utils.DownloadOpUtils;
import io.beanvortex.bitkip.utils.FileOpener;
import io.beanvortex.bitkip.utils.IOUtils;
import io.beanvortex.bitkip.controllers.DetailsController;
import io.beanvortex.bitkip.exceptions.DeniedException;
import io.beanvortex.bitkip.models.DownloadModel;
import io.beanvortex.bitkip.models.DownloadStatus;
import io.beanvortex.bitkip.repo.DownloadsRepo;
import io.beanvortex.bitkip.utils.DownloadUtils;
import javafx.application.Platform;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.*;
import java.nio.channels.Channels;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

import static io.beanvortex.bitkip.config.AppConfigs.*;

public class ChunksDownloadTask extends DownloadTask {
    private final int chunks;
    private long speedLimit;
    private final long byteLimit;
    private boolean isSpeedLimited;
    private final List<FileChannel> fileChannels = new ArrayList<>();
    private final List<Path> filePaths = new ArrayList<>();
    private volatile boolean paused;
    private volatile boolean isCalculating;
    private final boolean isByteLimited;
    private ExecutorService executor;
    private boolean blocking;
    private String url;
    private long bytesToDownloadEachInCycleLimited;
    private boolean newLimitSet;
    private long lastModified;
    private final Runnable graphicalPause;
    private final String tmpFolderPath;
    private final long bytesForEach;
    private final long fileSize;

    public ChunksDownloadTask(DownloadModel downloadModel, long speedLimit, long byteLimit, Runnable graphicalPause) throws DeniedException {
        super(downloadModel);
        if (downloadModel.getChunks() == 0)
            throw new IllegalArgumentException("To download file in chunks, chunks must not be 0");
        if (byteLimit == 0)
            throw new DeniedException("File did not download due to 0 bytes chosen to download");
        this.speedLimit = speedLimit;
        this.byteLimit = byteLimit;
        this.graphicalPause = graphicalPause == null ? () -> {
        } : graphicalPause;
        isByteLimited = true;
        isSpeedLimited = speedLimit != 0;
        fileSize = downloadModel.getSize();
        chunks = downloadModel.getChunks();
        bytesForEach = fileSize / chunks;
        tmpFolderPath = Paths.get(downloadModel.getFilePath()).getParent() + File.separator + ".temp" + File.separator;
    }


    @Override
    protected Long call() {
        try {
            url = downloadModel.getUri();
            var file = new File(downloadModel.getFilePath());
            if (file.exists() && isCompleted(file, mainTableUtils))
                return 0L;
            var parentFolder = Path.of(file.getPath()).getParent().toFile();
            if (!parentFolder.exists())
                parentFolder.mkdir();
            downloadInChunks();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return 0L;
    }


    private void downloadInChunks()
            throws IOException, InterruptedException, ExecutionException {
        if (isAlreadyDownloaded()) {
            paused = false;
            return;
        }
        var con = DownloadUtils.connect(url, downloadModel.getCredentials(), true);
        lastModified = con.getLastModified();
        con.disconnect();
        calculateSpeedAndProgress();
        var futures = prepareParts();
        if (!futures.isEmpty()) {
            isCalculating = true;
            log.info("Downloading : {}", downloadModel);
            for (var future : futures)
                future.get();
        }
    }

    private boolean isAlreadyDownloaded() throws IOException {
        var filesSizeOnDisk = 0L;
        for (int i = 0; i < chunks; i++) {
            var filePath = tmpFolderPath + downloadModel.getName() + "#" + i;
            filePaths.add(Paths.get(filePath));
            if (Files.exists(filePaths.get(i)))
                filesSizeOnDisk += Files.size(filePaths.get(i));
        }
        if (Files.exists(Path.of(downloadModel.getFilePath() + ".merging")))
            return true;
        return filesSizeOnDisk == downloadModel.getSize();
    }

    private List<Future<?>> prepareParts() throws IOException {
        var futures = new ArrayList<Future<?>>();
        var to = bytesForEach;
        var from = 0L;
        var fromContinue = 0L;
        if (!Files.exists(Path.of(tmpFolderPath)))
            new File(tmpFolderPath).mkdir();
        var lastPartSize = fileSize - ((chunks - 1) * bytesForEach);
        for (int i = 0; i < chunks; i++, from = to, to += bytesForEach) {
            var partFile = filePaths.get(i).toFile();
            var existingFileSize = 0L;
            if (!partFile.exists())
                partFile.createNewFile();
            else {
                existingFileSize = IOUtils.getFileSize(partFile);
                if (i + 1 != chunks && existingFileSize == bytesForEach)
                    continue;

                if (i + 1 == chunks && existingFileSize == lastPartSize)
                    continue;
            }

            fromContinue = from + existingFileSize;

            if (i + 1 == chunks && to != fileSize) {
                to = fileSize;
                if (fromContinue == to)
                    break;
            }

            var finalTo = to - 1;
            addFutures(existingFileSize, futures, partFile, fromContinue, from, finalTo);
        }
        return futures;
    }

    private void addFutures(long fileSize, ArrayList<Future<?>> futures,
                            File partFile, long fromContinue, long from, long to) {
        Future<?> c;
        if (isSpeedLimited) {
            bytesToDownloadEachInCycleLimited = speedLimit / chunks;
            c = executor.submit(() -> {
                try {
                    performSpeedLimitedDownload(fromContinue, from, to,
                            partFile, fileSize, 0, 0);
                } catch (IOException e) {
                    this.pause(graphicalPause);
                    throw new RuntimeException(e);
                }
            });
        } else {
            c = executor.submit(() -> {
                try {
                    performDownload(fromContinue, from, to, partFile, fileSize, 0, 0);
                } catch (IOException e) {
                    this.pause(graphicalPause);
                    throw new RuntimeException(e);
                }
            });
        }
        futures.add(c);
    }


    private void performDownload(long fromContinue, long from, long to, File partFile,
                                 long existingFileSize, int rateLimitCount, int retries)
            throws IOException {
        try {
            var con = DownloadUtils.connect(url, downloadModel.getCredentials(), false);
            con.addRequestProperty("Range", "bytes=" + fromContinue + "-" + to);
            var out = new FileOutputStream(partFile, partFile.exists());
            var fileChannel = out.getChannel();
            fileChannels.add(fileChannel);
            var byteChannel = Channels.newChannel(con.getInputStream());
            fileChannel.transferFrom(byteChannel, existingFileSize, to - fromContinue + 1);
            fileChannel.close();
            con.disconnect();
        } catch (SocketTimeoutException | UnknownHostException | SocketException s) {
            retries++;
            if (!paused && (continueOnLostConnectionLost || retries != downloadRetryCount)) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ignore) {
                }
                var currFileSize = IOUtils.getFileSize(partFile);
                performDownload(from + currFileSize, from, to, partFile, currFileSize, rateLimitCount, retries);
            }
        } catch (ClosedChannelException ignore) {
        }

        // when connection has been closed by the server
        var currFileSize = IOUtils.getFileSize(partFile);
        if (!paused && currFileSize != (to - from + 1)
                && (continueOnLostConnectionLost || downloadRateLimitCount < rateLimitCount)) {
            rateLimitCount++;
            performDownload(from + currFileSize, from, to, partFile, currFileSize, rateLimitCount, retries);
        }

    }


    private void performSpeedLimitedDownload(long fromContinue, long from, long to,
                                             File partFile, long existingFileSize,
                                             int rateLimitCount, int retries) throws IOException {
        if (retries != downloadRetryCount) {
            try {
                var con = DownloadUtils.connect(url, downloadModel.getCredentials(), false);
                if (!downloadModel.isResumable())
                    con.setRequestProperty("User-Agent", userAgent);
                con.addRequestProperty("Range", "bytes=" + fromContinue + "-" + to);
                var out = new FileOutputStream(partFile, partFile.exists());
                var fileChannel = out.getChannel();
                fileChannels.add(fileChannel);
                var byteChannel = Channels.newChannel(con.getInputStream());
                long finalExistingFileSize = existingFileSize;
                while (from + finalExistingFileSize < to) {
                    fileChannel.transferFrom(byteChannel, finalExistingFileSize, bytesToDownloadEachInCycleLimited);
                    finalExistingFileSize += bytesToDownloadEachInCycleLimited;
                    try {
                        Thread.sleep(ONE_SEC);
                    } catch (InterruptedException ignore) {
                    }
                }
                fileChannel.close();
                con.disconnect();
            } catch (SocketTimeoutException | UnknownHostException s) {
                if (!paused) {
                    retries++;
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException ignore) {
                    }
                    var currFileSize = IOUtils.getFileSize(partFile);
                    performSpeedLimitedDownload(from + currFileSize, from, to, partFile,
                            currFileSize, rateLimitCount, retries);
                }
            } catch (ClosedChannelException ignore) {
            }
            var currFileSize = IOUtils.getFileSize(partFile);
            if (!paused && currFileSize != (to - from + 1) && downloadRateLimitCount < rateLimitCount) {
                rateLimitCount++;
                performSpeedLimitedDownload(from + currFileSize, from, to, partFile, currFileSize
                        , rateLimitCount, retries);
            }
        }
    }


    private void calculateSpeedAndProgress() {
        Runnable runnable = () -> {
            Thread.currentThread().setName("calculator: " + Thread.currentThread().getName());
            try {
                while (!isCalculating) Thread.onSpinWait();
                Thread.sleep(ONE_SEC);
                while (!paused) {
                    var currentFileSize = 0L;
                    for (int i = 0; i < chunks; i++)
                        currentFileSize += Files.size(filePaths.get(i));
                    updateProgress(currentFileSize, fileSize);
                    updateValue(currentFileSize);
                    if (isByteLimited && currentFileSize >= byteLimit)
                        pause(graphicalPause);
                    Thread.sleep(ONE_SEC);
                }
            } catch (InterruptedException | NoSuchFileException ignore) {
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };
        if (lessCpuIntensive)
            new Thread(runnable).start();
        else
            executor.submit(runnable);
    }

    @Override
    public void pause(Runnable graphicalPause) {
        if (paused)
            return;
        paused = true;
        log.info("Paused download: {}", downloadModel);
        graphicalPause.run();
        succeeded();
    }

    @Override
    protected void failed() {
        log.info("Failed {}: {}", downloadModel.getName(), getException().getMessage());
        pause(graphicalPause);
    }

    @Override
    protected void succeeded() {
        // !blocking skips merging in queue and downloads the next file
        if (!Platform.isFxApplicationThread() && !blocking)
            runFinalization();
        else {
            // merge one at a time
            if (blocking && downloadModel.getDownloadStatus() == DownloadStatus.Wait_Merge)
                runFinalization();
            else
                executor.submit(this::runFinalization);
        }
    }

    private void runFinalization() {
        try {
            for (var channel : new ArrayList<>(fileChannels))
                if (channel != null)
                    channel.close();
            var dmOpt = activeDownloads.stream()
                    .filter(c -> c.equals(downloadModel))
                    .findFirst();
            if (dmOpt.isPresent() && !isPaused()) {
                var download = dmOpt.get();
                if (!newLimitSet)
                    download.setDownloadStatus(DownloadStatus.Paused);
                if (DownloadOpUtils.mergeFiles(download, filePaths, executor)) {
                    log.info("File successfully downloaded: {}", download);
                    download.setCompleteDate(LocalDateTime.now());
                    download.setDownloadStatus(DownloadStatus.Completed);
                    download.setDownloaded(download.getSize());
                    download.setProgress(100);
                    mainTableUtils.refreshTable();
                    DownloadsRepo.updateDownloadCompleteDate(download);
                    updateProgress(1, 1);
                    activeDetails.stream().filter(dc -> dc.getDownloadModel().equals(download))
                            .findFirst().ifPresentOrElse(dc -> dc.onComplete(download),
                                    () -> {
                                        if (download.isShowCompleteDialog())
                                            DownloadOpUtils.openDetailsStage(download);
                                    });
                    if (download.isOpenAfterComplete())
                        FileOpener.open(new File(download.getFilePath()));
                } else if (!newLimitSet)
                    activeDetails.stream().filter(dc -> dc.getDownloadModel().equals(download))
                            .forEach(DetailsController::onPause);

            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        } finally {
            DownloadsRepo.updateDownloadProgress(downloadModel);
            DownloadsRepo.updateDownloadLastTryDate(downloadModel);
            activeDownloads.remove(downloadModel);
            mainTableUtils.refreshTable();
            if (lastModified == 0) {
                var con2 = DownloadUtils.connect(url, downloadModel.getCredentials(), true);
                lastModified = con2.getLastModified();
                con2.disconnect();
                if (lastModified == 0)
                    lastModified = System.currentTimeMillis();
            }
            var fileTime = FileTime.fromMillis(lastModified);
            try {
                Files.setLastModifiedTime(Path.of(downloadModel.getFilePath()), fileTime);
            } catch (IOException ignore) {
            }
            if (executor != null && !blocking)
                executor.shutdownNow();
            System.gc();
            if (!newLimitSet)
                whenDone();
            else
                newLimitSet = false;
        }
    }

    @Override
    public void setExecutor(ExecutorService executor) {
        this.executor = executor;
    }

    @Override
    public boolean isPaused() {
        return paused;
    }

    @Override
    public void setBlocking(boolean blocking) {
        this.blocking = blocking;
    }

    @Override
    public void runBlocking() {
        try {
            call();
        } catch (Exception e) {
            failed();
            throw new RuntimeException(e);
        }
        succeeded();
    }

    public void setSpeedLimit(long speedLimit) {
        this.speedLimit = speedLimit;
        if (isSpeedLimited && speedLimit != 0)
            bytesToDownloadEachInCycleLimited = speedLimit / chunks;
        else {
            newLimitSet = true;
            pause(graphicalPause);
            try {
                DownloadOpUtils.triggerDownload(downloadModel, speedLimit, downloadModel.getSize(), true, false, graphicalPause);
            } catch (ExecutionException | InterruptedException e) {
                throw new RuntimeException(e);
            }
        }
        this.isSpeedLimited = true;
    }
}
