package io.beanvortex.bitkip.api;

import io.beanvortex.bitkip.models.BatchURLModel;
import io.beanvortex.bitkip.models.LinkModel;
import io.beanvortex.bitkip.utils.FxUtils;
import io.helidon.webserver.Routing;
import io.helidon.webserver.ServerRequest;
import io.helidon.webserver.ServerResponse;
import io.helidon.webserver.Service;
import javafx.application.Platform;

import java.util.List;


public class BatchService implements Service {
    @Override
    public void update(Routing.Rules rules) {
        rules.post("/", this::doPost);
    }

    private void doPost(ServerRequest req, ServerResponse res) {
            var urlModel = req.content().as(BatchURLModel.class);
            urlModel.thenAccept(batchURLModel -> {
                List<LinkModel> links;
                links = BatchURLModel.convertToLinks(batchURLModel);
                if (links.isEmpty()){
                    res.status(400).send("Empty data sent by extension");
                    return;
                }
                Platform.runLater(() -> FxUtils.newBatchListStage(links, null));
                res.status(200).send();
            });
    }

}
