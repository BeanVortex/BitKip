package io.beanvortex.bitkip.task;

import io.beanvortex.bitkip.models.DownloadModel;
import io.beanvortex.bitkip.models.DownloadStatus;
import io.beanvortex.bitkip.repo.DownloadsRepo;
import javafx.concurrent.Task;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.ExecutorService;

import static io.beanvortex.bitkip.config.AppConfigs.*;
import static io.beanvortex.bitkip.utils.IOUtils.checkAvailableSpace;

public class MergeTask extends Task<Long> {

    private static final long ONE_SEC = 1000;
    private final DownloadModel dm;
    private final List<Path> filePaths;
    private final ExecutorService executor;
    private volatile boolean isCalculating;
    private volatile boolean done;

    public MergeTask(DownloadModel downloadModel, List<Path> filePaths, ExecutorService executor) {
        this.dm = downloadModel;
        this.filePaths = filePaths;
        this.executor = executor;
    }


    @Override
    protected Long call() throws Exception {

        final long total = dm.getSize();
        final long eachChunkSize = dm.getSize() / dm.getChunks();
        final long neededFileSize = total + eachChunkSize;
        final int n = filePaths.size();
        final var partPath = Path.of(dm.getFilePath() + ".merging");
        final var finalPath = partPath.resolveSibling(dm.getName());
        calculateSpeedAndProgress(dm.getSize(), partPath);

        // getting the available chunk
        int first = -1;
        for (int i = 0; i < n; i++)
            if (Files.exists(filePaths.get(i))) {
                first = i;
                break;
            }

        // Every chunk is already merged. A crash may have hit before the final rename.
        if (first == -1) {
            if (Files.exists(partPath) && Files.size(partPath) == total) {
                moveToFinal(partPath, finalPath);
                done = true;
                return total;
            }
            return 0L;
        }

        // All chunks from 'first' onward must exist, or the download isn't complete yet.
        long remainingBytes = 0;
        for (int i = first; i < n; i++) {
            var p = filePaths.get(i);
            if (!Files.exists(p))
                return 0L;
            var s = Files.size(p);
            remainingBytes += s;
        }

        // Already-merged bytes + chunks left must equal the full size.
        if (chunkOffset(first) + remainingBytes != total)
            return 0L;

        checkAvailableSpace(filePaths.get(first), neededFileSize);

        if (dm.getDownloaded() == 0)
            dm.setDownloaded(total);

        dm.setDownloadStatus(DownloadStatus.Merging);
        DownloadsRepo.updateTableStatus(dm);
        mainTableUtils.refreshTable();

        try (var out = FileChannel.open(partPath,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            isCalculating = true;
            for (int i = first; i < n; i++) {
                long offset = chunkOffset(i);

                // Bytes past this chunk's offset may be a half-written copy of it, so drop them.
                // If the file is shorter than the offset, data was lost and can't be rebuilt.
                if (out.size() < offset)
                    throw new IOException("Merged file is shorter than expected at chunk " + i + ", you may need to restart download");
                out.truncate(offset);
                out.position(offset);

                var chunkPath = filePaths.get(i);
                try (var in = FileChannel.open(chunkPath, StandardOpenOption.READ)) {
                    long size = in.size(), pos = 0;
                    while (pos < size) {
                        long transferred = in.transferTo(pos, size - pos, out);
                        if (transferred <= 0)
                            throw new IOException("Transfer stalled on chunk " + i);
                        pos += transferred;
                    }
                }

                // flushing
                out.force(true);
                Files.delete(chunkPath);
            }
        }

        moveToFinal(partPath, finalPath);
        done = true;
        return total;
    }

    /** Start of chunk i in the merged file. All chunks have equal size except the last. */
    private long chunkOffset(int index) {
        return index * (dm.getSize() / filePaths.size());
    }

    private void moveToFinal(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }


    private void calculateSpeedAndProgress(long fileSize, Path partPath) {
        Runnable runnable = () -> {
            Thread.currentThread().setName("calculator: " + Thread.currentThread().getName());
            try {
                while (!isCalculating) Thread.onSpinWait();
                while (!done) {
                    var currentFileSize = Files.size(partPath);
                    updateValue(currentFileSize);
                    updateProgress(currentFileSize, fileSize);
                    Thread.sleep(ONE_SEC);
                }
            } catch (NoSuchFileException ignore){
            } catch (InterruptedException | IOException e) {
                throw new RuntimeException(e);
            }
        };
        if (lessCpuIntensive)
            new Thread(runnable).start();
        else
            executor.submit(runnable);
    }
}
