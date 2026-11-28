package io.beanvortex.bitkip.task;

import io.beanvortex.bitkip.controllers.BatchDownload;
import io.beanvortex.bitkip.models.Credentials;
import io.beanvortex.bitkip.utils.DownloadUtils;
import io.beanvortex.bitkip.models.LinkModel;
import javafx.concurrent.Task;
import lombok.Setter;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.List;


public class LinkDataTask extends Task<Flux<LinkModel>> {

    private final List<LinkModel> links;
    private final Credentials credentials;
    @Setter
    private boolean cancel;

    public LinkDataTask(List<LinkModel> links, Credentials credentials) {
        this.links = links;
        this.credentials = credentials;
    }

    @Override
    protected Flux<LinkModel> call() {
        return Flux.create(fluxSink -> {
            for (var lm : links) {
                if (cancel)
                    break;
                HttpURLConnection connection;
                try {
                    connection = DownloadUtils.connect(lm.getUri(), credentials, true);
                } catch (IOException e) {
                    fluxSink.error(new RuntimeException(e));
                    return;
                }
                var uri = lm.getUri();
                var fileSize = DownloadUtils.getFileSize(connection);
                var fileName = DownloadUtils.extractFileName(uri, connection);
                var secondaryQueue = BatchDownload.getSecondaryQueueByFileName(fileName);
                if (lm.getPath() == null || lm.getPath().isEmpty()) {
                    var path = DownloadUtils.determineLocation(fileName);
                    lm.setPath(path);
                }
                lm.setName(DownloadUtils.getNewFileNameIfExists(fileName, lm.getPath()));
                lm.setSize(fileSize);
                if (!lm.getQueues().contains(secondaryQueue))
                    lm.getQueues().add(secondaryQueue);
                lm.setResumable(DownloadUtils.canResume(connection));
                fluxSink.next(lm);
            }
            fluxSink.complete();
        });
    }

}
