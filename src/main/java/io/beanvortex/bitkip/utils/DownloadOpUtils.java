package io.beanvortex.bitkip.utils;

import io.beanvortex.bitkip.controllers.DetailsController;
import io.beanvortex.bitkip.exceptions.DeniedException;
import io.beanvortex.bitkip.models.*;
import io.beanvortex.bitkip.repo.DatabaseHelper;
import io.beanvortex.bitkip.repo.DownloadsRepo;
import io.beanvortex.bitkip.repo.QueuesRepo;
import io.beanvortex.bitkip.task.ChunksDownloadTask;
import io.beanvortex.bitkip.task.DownloadTask;
import io.beanvortex.bitkip.task.MergeTask;
import io.beanvortex.bitkip.task.SpecialDownloadTask;
import javafx.application.Platform;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.stage.Stage;
import org.apache.commons.lang3.time.DurationFormatUtils;
import org.controlsfx.control.Notifications;

import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.sun.jna.Platform.*;
import static io.beanvortex.bitkip.config.AppConfigs.*;
import static io.beanvortex.bitkip.repo.DownloadsRepo.*;
import static io.beanvortex.bitkip.utils.Defaults.ALL_DOWNLOADS_QUEUE;
import static io.beanvortex.bitkip.utils.DownloadUtils.determineLocation;
import static io.beanvortex.bitkip.utils.DownloadUtils.getNewFileNameIfExists;
import static io.beanvortex.bitkip.utils.IOUtils.formatBytes;
import static io.beanvortex.bitkip.utils.Validations.maxChunks;

public class DownloadOpUtils {

    /**
     * @param blocking of course, it should be done in concurrent environment otherwise it will block the main thread.
     *                 mostly using for queue downloading
     */
    public static void triggerDownload(DownloadModel dm, long speed, long bytes, boolean resume, boolean blocking, Runnable graphicalPause) throws ExecutionException, InterruptedException {

        try {
            Validations.fillNotFetchedData(dm);
            IOUtils.checkAvailableSpace(dm.getFilePath(), dm.getSize());
        } catch (IOException e) {
            var observedDownload = mainTableUtils.getObservedDownload(dm);
            dm.setDownloadStatus(DownloadStatus.Paused);
            if (observedDownload != null)
                observedDownload.setDownloadStatus(dm.getDownloadStatus());
            throw new RuntimeException(e);
        }

        DownloadTask downloadTask;
        if (dm.getChunks() == 0)
            downloadTask = new SpecialDownloadTask(dm, graphicalPause);
        else {
            try {
                downloadTask = new ChunksDownloadTask(dm, speed, bytes, graphicalPause);
            } catch (DeniedException e) {
                throw new RuntimeException(e);
            }
        }

        if (dm.getSize() == -1)
            downloadTask.valueProperty().addListener((_, _, n) -> mainTableUtils.updateDownloadedNoSize(n, dm));
        else
            downloadTask.valueProperty().addListener((_, o, n) -> {
                if (o == null)
                    o = n;
                var currentSpeed = (n - o);
                if (n <= 0)
                    currentSpeed = 0;
                mainTableUtils.updateDownloadSpeedAndRemaining(currentSpeed, dm, n, false);
            });

        downloadTask.progressProperty().addListener((_, _, n) ->
                mainTableUtils.updateDownloadProgress(n.floatValue() * 100, dm));
        downloadTask.setBlocking(blocking);
        dm.setDownloadTask(downloadTask);
        activeDownloads.add(dm);
        activeDetails.stream().filter(dc -> dc.getDownloadModel().equals(dm))
                .forEach(DetailsController::initDownloadListeners);
        if (!resume) {
            DownloadsRepo.insertDownload(dm);
            mainTableUtils.addRow(dm);
        }

        var executor = lessCpuIntensive ? Executors.newVirtualThreadPerTaskExecutor() : Executors.newCachedThreadPool();
        downloadTask.setExecutor(executor);
        log.info(("Starting download in " + (blocking ? "blocking" : "non-blocking") + ": %s").formatted(dm));
        if (blocking)
            downloadTask.runBlocking();
        else
            executor.submit(downloadTask);

    }

    public static void startDownload(DownloadModel dm, long speedLimit, long byteLimit, boolean resume, boolean blocking, Runnable graphicalPause) {
        if (!activeDownloads.contains(dm)) {
            dm.setLastTryDate(LocalDateTime.now());
            dm.setDownloadStatus(DownloadStatus.Trying);
            if (!resume)
                dm.setTurnOffMode(TurnOffMode.NOTHING);
            DownloadsRepo.updateDownloadLastTryDate(dm);
            mainTableUtils.refreshTable();
            try {
                if (byteLimit <= 0)
                    byteLimit = dm.getSize();
                triggerDownload(dm, speedLimit, byteLimit, resume, blocking, graphicalPause);
            } catch (ExecutionException | InterruptedException e) {
                throw new RuntimeException(e);
            }
        }
    }

    /**
     * Resumes downloads non-blocking
     */
    public static void resumeDownloads(List<DownloadModel> dms, long speedLimit, long byteLimit, Runnable graphicalPause) {
        dms.stream().filter(dm -> !activeDownloads.contains(dm))
                .forEach(dm -> {
                    dm.setLastTryDate(LocalDateTime.now());
                    dm.setDownloadStatus(DownloadStatus.Trying);
                    dm.setShowCompleteDialog(showCompleteDialog);
                    dm.setOpenAfterComplete(false);
                    dm.setSpeedLimit(speedLimit);
                    DownloadsRepo.updateDownloadLastTryDate(dm);
                    mainTableUtils.refreshTable();
                    if (dm.isResumable()) {
                        log.info("Resuming download : {}", dm);
                        startDownload(dm, speedLimit, byteLimit, true, false, graphicalPause);
                    } else
                        restartDownload(dm, graphicalPause);
                    activeDetails.stream().filter(dc -> dc.getDownloadModel().equals(dm))
                            .forEach(DetailsController::initDownloadListeners);
                });
    }

    public static void restartDownloads(List<DownloadModel> dms, Runnable graphicalPause) {
        var header = "Restarting download(s)";
        var v = "Are you sure you want to restart ";
        var content = dms.size() == 1 ? v + dms.getFirst().getName() + " ?" : v + "selected downloads?";
        content += "\nIf the files exist, they will be deleted";
        if (FxUtils.askWarning(header, content))
            dms.forEach(dm -> restartDownload(dm, graphicalPause));
    }

    private static void restartDownload(DownloadModel dm, Runnable graphicalPause) {
        log.info("Restarting download : {}", dm);
        IOUtils.deleteDownload(dm);
        var lastTryDate = LocalDateTime.now();
        var dmId = dm.getId();
        dm.setDownloaded(0);
        dm.setProgress(0);
        dm.setCompleteDate(null);
        dm.setLastTryDate(lastTryDate);
        dm.setTurnOffMode(TurnOffMode.NOTHING);
        dm.setDownloadStatus(DownloadStatus.Restarting);
        mainTableUtils.refreshTable();
        String[] cols = {COL_DOWNLOADED, COL_PROGRESS, COL_COMPLETE_DATE, COL_LAST_TRY_DATE, COL_TURNOFF_MODE};
        String[] values = {"0", "0", "NULL", lastTryDate.toString(), dm.getTurnOffMode().name()};
        DatabaseHelper.updateCols(cols, values, DatabaseHelper.DOWNLOADS_TABLE_NAME, dmId);
        try {
            triggerDownload(dm, 0, dm.getSize(), true, false, graphicalPause);
        } catch (ExecutionException | InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    public static void pauseDownloads(List<DownloadModel> dms) {
        dms.forEach(DownloadOpUtils::pauseDownload);
    }

    public static void pauseDownload(DownloadModel dm) {
        activeDownloads.stream()
                .filter(c -> c.equals(dm))
                .findFirst().ifPresent(dm2 -> dm2.getDownloadTask().pause(() -> {
                    dm.setDownloadStatus(DownloadStatus.Paused);
                    mainTableUtils.refreshTable();
                }));
    }

    public static boolean mergeFiles(DownloadModel dm, List<Path> filePaths, ExecutorService executor) throws IOException {
        if (activeMerges.contains(dm))
            return false;

        var mergeTask = new MergeTask(dm, filePaths, executor);
        activeMerges.add(dm);
        dm.setMergeTask(mergeTask);
        mergeTask.valueProperty().addListener((_, o, n) -> {
            if (o == null)
                o = n;

            var currentSpeed = n <= 0 ? 0 : (n - o);
            if (currentSpeed < 0)
                currentSpeed = 0;
            var finalSpeed = currentSpeed;
            Platform.runLater(() -> mainTableUtils.updateDownloadSpeedAndRemaining(finalSpeed, dm, n, true));

            var details = activeDetails.stream()
                    .filter(dc -> dc.getDownloadModel().equals(dm))
                    .findFirst();
            if (details.isPresent()) {
                var speedLbl = details.get().getSpeedLbl();
                var downloadedLbl = details.get().getDownloadedOfLbl();
                var delta = dm.getSize() - n;
                var div = finalSpeed == 0 ? 0 : delta / finalSpeed;
                var remaining = DurationFormatUtils.formatDuration(div * 1000, "dd:HH:mm:ss");
                Platform.runLater(() -> {
                    details.get().setPauseButtonDisable(true);
                    details.get().updateLabels("Status: " + DownloadStatus.Merging.name(), "Remaining: " + remaining);
                    speedLbl.setText(formatBytes(finalSpeed));
                    downloadedLbl.setText("%s / %s".formatted(
                            formatBytes(n), formatBytes(dm.getSize())));
                });
            }

        });


        mergeTask.progressProperty().addListener((_, _, n) -> {
            dm.setProgress(n.floatValue() * 100);
            var details = activeDetails.stream()
                    .filter(dc -> dc.getDownloadModel().equals(dm))
                    .findFirst();
            if (details.isPresent()) {
                var progressBar = details.get().getProgressBar();
                Platform.runLater(() -> progressBar.setProgress(n.floatValue()));
            }
        });
        mergeTask.run();
        activeMerges.remove(dm);
        dm.setMergeTask(null);
        return Files.size(Path.of(dm.getFilePath())) == dm.getSize();
    }

    public static void deleteDownloads(ObservableList<DownloadModel> dms, boolean withFiles) {
        if (dms.isEmpty())
            return;
        var header = "Delete selected downloads?";
        if (dms.size() == 1)
            header = "Delete " + dms.getFirst().getName();
        var content = "Are you sure you want to delete selected download(s)?";
        if (withFiles)
            content += "\nFiles are deleted";
        boolean result = withFiles ? FxUtils.askRed(header, content) : FxUtils.askWarning(header, content);
        if (result) {
            dms.forEach(dm -> {
                activeDownloads.stream().filter(c -> c.equals(dm))
                        .findFirst()
                        .ifPresent(dm2 -> dm2.getDownloadTask().pause(() -> {
                            dm.setDownloadStatus(DownloadStatus.Paused);
                            mainTableUtils.refreshTable();
                        }));
                var logMsg = "download deleted: ";
                if (withFiles) {
                    IOUtils.deleteDownload(dm);
                    logMsg = "download deleted with file: ";
                }
                DownloadsRepo.deleteDownload(dm);
                log.info("{}{}", logMsg, dm);
                var openDownloadingsCopy = new ArrayList<>(activeDetails);
                openDownloadingsCopy.stream().filter(dc -> dc.getDownloadModel().equals(dm))
                        .forEach(DetailsController::closeStage);
            });

            mainTableUtils.remove(dms);
        }
    }

    public static void newDownload(boolean isSingle) {
        mainTableUtils.clearSelection();
        FxUtils.newDownloadStage(isSingle, null);
    }

    public static void openDetailsStage(DownloadModel dm) {
        if (!Platform.isFxApplicationThread())
            Platform.runLater(() -> FxUtils.newDetailsStage(dm));
        else
            FxUtils.newDetailsStage(dm);
    }

    public static void openFiles(ObservableList<DownloadModel> dms) {
        dms.stream()
                .filter(dm -> dm.getDownloadStatus() == DownloadStatus.Completed)
                .map(dm -> new File(dm.getFilePath()))
                .forEach(FileOpener::open);
    }

    public static void openContainingFolder(DownloadModel dm) {
        if (dm == null)
            return;
        openContainingFolder(dm.getFilePath());
    }

    public static void openContainingFolder(String filePath) {
        try {
            var desktop = Desktop.getDesktop();
            File file = new File(filePath);
            if (desktop.isSupported(Desktop.Action.OPEN)) {
                log.info("Opening containing folder");
                if (isWindows()) {
                    if (!file.isDirectory())
                        Runtime.getRuntime().exec(new String[]{"explorer", "/select,", file.getAbsolutePath()});
                    else
                        Runtime.getRuntime().exec(new String[]{"explorer", file.getAbsolutePath()});
                } else if (isLinux() || isSolaris() || isFreeBSD() || isOpenBSD())
                    Runtime.getRuntime().exec(new String[]{"xdg-open", file.getParentFile().getAbsolutePath()});
                else if (isMac())
                    Runtime.getRuntime().exec(new String[]{"open", file.getAbsolutePath()});
            } else {
                log.warn("Desktop is not supported to open containing folder");
                Notifications.create()
                        .title("Not Supported")
                        .text("Your operating system does not support this action")
                        .showError();
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public static void refreshDownload(ObservableList<DownloadModel> selected) {
        if (selected.size() != 1)
            return;
        FxUtils.newRefreshStage(selected.getFirst());
    }

    public static void importLinks(ActionEvent e) {
        var links = IOUtils.readLinksFromFile(e);
        if (links == null || links.isEmpty()) {
            log.warn("No links found in the file");
            Notifications.create()
                    .title("No links found")
                    .text("The file you choose does not have any http url, make sure that links are separated by enter character")
                    .showWarning();
            return;
        }
        FxUtils.newBatchListStage(links, null);
    }

    public static void exportLinks(String queue) {
        try {
            var urls = DownloadsRepo.getDownloadsByQueueName(queue, false)
                    .stream().map(DownloadModel::getUri)
                    .toList();
            IOUtils.writeLinksToFile(urls, queue);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        Notifications.create()
                .title("Export successful")
                .text("File exported successfully to " + exportedLinksPath)
                .showInformation();
    }

    public static void exportLinks(List<String> urls) {
        try {
            IOUtils.writeLinksToFile(urls, "selected");
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        Notifications.create()
                .title("Export successful")
                .text("File exported successfully to " + exportedLinksPath)
                .showInformation();
    }

    public static void downloadImmediately(SingleURLModel urlModel, Runnable graphicalPause) {
        var dm = new DownloadModel();
        var url = urlModel.url();
        var fileName = urlModel.filename();
        var fileSize = urlModel.fileSize();
        dm.setUri(url);
        try {
            var conn = DownloadUtils.connect(url, null, true);
            var canResume = DownloadUtils.canResume(conn);
            dm.setResumable(canResume);
            dm.setChunks(canResume ? maxChunks(fileSize) : 0);
            dm.setProgress(0);
            dm.setSize(fileSize);
            dm.setAddDate(LocalDateTime.now());
            dm.setAddToQueueDate(LocalDateTime.now());
            dm.setShowCompleteDialog(showCompleteDialog);
            dm.setOpenAfterComplete(false);
            var path = DownloadUtils.determineLocation(fileName);
            if (addSameDownload)
                fileName = getNewFileNameIfExists(fileName, path);
            dm.setFilePath(path + fileName);
            var newFileName = getNewFileNameIfExists(fileName, path);
            fileName = addSameDownload ? newFileName : fileName;
            if (!newFileName.equals(fileName))
                throw new DeniedException("This url and name exists for this location. Change location or name");

            dm.setName(fileName);

            var queue = DownloadUtils.determineQueue(fileName);
            var allDownloadsQueue = QueuesRepo.findByName(ALL_DOWNLOADS_QUEUE, false);
            dm.getQueues().add(allDownloadsQueue);
            dm.getQueues().add(queue);
            dm.setDownloadStatus(DownloadStatus.Trying);
            DownloadOpUtils.startDownload(dm, 0, dm.getSize(), false, false, graphicalPause);
            Notifications.create()
                    .title("Downloading now ...")
                    .text(dm.getName())
                    .showInformation();
        } catch (DeniedException e) {
            throw new RuntimeException(e);
        }

    }

    public static void pauseAllDownloads() {
        var cpyStartedQueues = new ArrayList<>(activeStartedQueues);
        cpyStartedQueues.forEach(q -> QueueUtils.stopQueue(q, false));
        pauseDownloads(activeDownloads);
    }

    public static void changeLocation(ObservableList<DownloadModel> selected, Stage stage) {

        final String[] path = {DownloadUtils.selectLocation(stage, false)};
        if (path[0] == null) {
            Notifications.create()
                    .title("No Directory Selected")
                    .text("Nothing changed")
                    .showError();
            return;
        }

        var executor = Executors.newCachedThreadPool();
        executor.submit(() -> {
            if (!path[0].endsWith(File.separator))
                path[0] += File.separator;

            selected.forEach(dm -> {
                path[0] = Paths.get(path[0]).normalize().toString();
                if (path[0].contains(Paths.get(downloadPath).normalize().toString()))
                    path[0] = determineLocation(dm.getName());
                var newFilePath = path[0] + dm.getName();
                IOUtils.moveDownloadFiles(dm, newFilePath);
                dm.setFilePath(newFilePath);
                mainTableUtils.refreshTable();
            });
            Platform.runLater(() ->
                    Notifications.create()
                            .title("Moved")
                            .text("Files moved to the new location(s):\n" + path[0])
                            .showConfirm()
            );
            executor.shutdownNow();
        });
    }

    public static void mergeUnmergedFiles() {
        var executor = Executors.newCachedThreadPool();
        executor.submit(() -> {
            var ifMerging = findIfMerging();
            ifMerging.forEach(dm -> {
                try {
                    var watchingDM = mainTableUtils.findDownload(dm.getId());
                    triggerDownload(watchingDM, 0, watchingDM.getSize(), true, true, () ->
                            Platform.runLater(() -> {
                                watchingDM.setDownloadStatus(DownloadStatus.Wait_Merge);
                                mainTableUtils.refreshTable();
                            }));
                } catch (ExecutionException | InterruptedException e) {
                    throw new RuntimeException(e);
                }
            });
        });
    }
}
