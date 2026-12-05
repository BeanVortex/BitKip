package io.beanvortex.bitkip.models;

import io.beanvortex.bitkip.repo.QueuesRepo;
import io.beanvortex.bitkip.utils.Validations;

import java.util.Collections;
import java.util.List;

import static io.beanvortex.bitkip.utils.Defaults.ALL_DOWNLOADS_QUEUE;

public record BatchURLModel(List<String> links) {

    public static List<LinkModel> convertToLinks(BatchURLModel urlModel) {
        var links = urlModel.links();
        if (links == null || links.isEmpty())
            return Collections.emptyList();
        var chunks = Validations.maxChunks(Long.MAX_VALUE);
        var allDownloadsQueue = QueuesRepo.findByName(ALL_DOWNLOADS_QUEUE, false);
        return urlModel.links().stream().map(s -> {
            var lm = new LinkModel(s, chunks);
            lm.getQueues().add(allDownloadsQueue);
            return lm;
        }).toList();
    }
}
