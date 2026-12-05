package io.beanvortex.bitkip.controllers;

import io.beanvortex.bitkip.BitKip;
import io.beanvortex.bitkip.config.AppConfigs;
import io.beanvortex.bitkip.exceptions.DeniedException;
import io.beanvortex.bitkip.models.*;
import io.beanvortex.bitkip.repo.DownloadsRepo;
import io.beanvortex.bitkip.task.LinkDataTask;
import io.beanvortex.bitkip.utils.Defaults;
import io.beanvortex.bitkip.utils.DownloadUtils;
import io.beanvortex.bitkip.utils.FxUtils;
import io.beanvortex.bitkip.utils.LinkTableUtils;
import io.beanvortex.bitkip.config.observers.QueueObserver;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.stage.Stage;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;
import org.kordamp.ikonli.javafx.FontIcon;

import java.io.File;
import java.net.URL;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.ResourceBundle;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static io.beanvortex.bitkip.config.AppConfigs.log;
import static io.beanvortex.bitkip.config.AppConfigs.mainTableUtils;
import static io.beanvortex.bitkip.config.observers.QueueSubject.getQueues;

public class BatchList implements QueueObserver {

    @FXML
    private PasswordField passwordField;
    @FXML
    private TextField locationField, usernameField;
    @FXML
    private CheckBox lastLocationCheck, authenticatedCheck;
    @FXML
    private ComboBox<QueueModel> queueCombo;
    @FXML
    private Button addBtn, newQueue, openLocation, refreshBtn, stopBtn;
    @FXML
    private TableView<LinkModel> linkTable;

    private volatile boolean fetchingStopped;

    private Stage stage;
    private LinkTableUtils linkTableUtils;
    private List<LinkModel> links;
    private static final QueueModel customQueue = new QueueModel("CUSTOM", false);
    private Credentials credentials;

    @FXML
    private void onAuthenticatedCheck() {
        toggleViewOfAuthorizeFields(authenticatedCheck.isSelected());
        usernameField.setText("");
        passwordField.setText("");
    }

    public void setCredential(Credentials credentials) {
        this.credentials = credentials;
        if (credentials != null) {
            authenticatedCheck.setSelected(true);
            authenticatedCheck.setDisable(true);
            usernameField.setText("***");
            passwordField.setText("***");
            toggleViewOfAuthorizeFields(false);
        }
    }


    @AllArgsConstructor
    @Getter
    @Setter
    public static class LocationData {
        private TextField locationField;
        private boolean change;
    }

    private LocationData location;

    @Override
    public void initialize(URL l, ResourceBundle resources) {
        addBtn.requestFocus();
        addBtn.setDisable(true);
        queueCombo.setDisable(true);
        newQueue.setGraphic(new FontIcon());
        refreshBtn.setGraphic(new FontIcon());
        stopBtn.setGraphic(new FontIcon());
        stopBtn.setVisible(false);
        stopBtn.setDisable(true);
        stopBtn.setOnAction(_ -> fetchingStopped = true);
        refreshBtn.setOnAction(_ -> fetchLinksData(this.links));
        toggleViewOfAuthorizeFields(false);
        location = new LocationData(locationField, true);
    }

    private void toggleViewOfAuthorizeFields(boolean visible) {
        usernameField.getParent().setManaged(visible);
        usernameField.getParent().setVisible(visible);
        passwordField.getParent().setManaged(visible);
        passwordField.getParent().setVisible(visible);
    }


    @Override
    public void setStage(Stage stage) {
        this.stage = stage;
        initAfterStage();
    }

    public void setData(List<LinkModel> links) {
        this.links = links;
        var refreshLinks = new Consumer<List<LinkModel>>() {
            @Override
            public void accept(List<LinkModel> links) {
                fetchLinksData(links);
            }
        };
        linkTableUtils = new LinkTableUtils(linkTable, links, refreshLinks, queueCombo, stage);
        linkTableUtils.tableInits();
        locationField.textProperty().addListener((_, _, n) -> {
            if (location.isChange()) {
                links.forEach(l -> l.setPath(n));
                linkTableUtils.refreshTable();
            } else location.setChange(true);
        });
        fetchLinksData(links);
    }


    private void fetchLinksData(List<LinkModel> links) {
        fetchingStopped = false;
        var executor = Executors.newCachedThreadPool();
        if (credentials == null || credentials.username().isBlank() || credentials.password().isBlank())
            credentials = new Credentials(usernameField.getText(), passwordField.getText());
        var linkTask = new LinkDataTask(links, credentials);
        linkTask.valueProperty().addListener((_, _, linkFlux) ->
                executor.submit(() -> {
                    Platform.runLater(() -> {
                        refreshBtn.setDisable(true);
                        refreshBtn.setVisible(false);
                        stopBtn.setDisable(false);
                        stopBtn.setVisible(true);
                    });
                    locationField.setDisable(true);
                    openLocation.setDisable(true);
                    linkFlux.takeUntil(_ -> fetchingStopped)
                            .subscribe(
                                    lm -> {
                                        linkTableUtils.updateLink(lm);
                                        if (!stage.isShowing())
                                            linkTask.setCancel(true);
                                    },
                                    this::errorLog,
                                    () -> {
                                        addBtn.setDisable(false);
                                        queueCombo.setDisable(false);
                                        Platform.runLater(() -> {
                                            refreshBtn.setDisable(false);
                                            refreshBtn.setVisible(true);
                                            stopBtn.setDisable(true);
                                            stopBtn.setVisible(false);
                                            initQueueCombo();
                                        });
                                        locationField.setDisable(false);
                                        openLocation.setDisable(false);
                                        locationField.setText(links.getFirst().getPath());
                                        executor.shutdown();
                                    }
                            );
                }));
        executor.submit(linkTask);
    }

    private void initQueueCombo() {
        var queues = links.getFirst().getQueues();
        // get selected queue if not selected any queue in batch download, get All downloads queue
        var selectedQueue = queues.size() == 3 ? queues.get(2) : queues.get(0);
        var queuesToShow = new ArrayList<>(getQueues().stream()
                .filter(qm -> qm.getName().equals(Defaults.ALL_DOWNLOADS_QUEUE) || !Defaults.staticQueueNames.contains(qm.getName()))
                .toList());
        queuesToShow.add(customQueue);
        queueCombo.setItems(FXCollections.observableArrayList(queuesToShow));
        queueCombo.valueProperty().addListener((_, _, selectedItem) ->  {
            if (selectedItem == null)
                return;
            var isCustomQueue = selectedItem.equals(customQueue);
            var disableLocation = selectedItem.hasFolder() || isCustomQueue;
            openLocation.setDisable(disableLocation);
            locationField.setDisable(disableLocation);
            lastLocationCheck.setDisable(disableLocation);
            if (isCustomQueue) {
                locationField.setText(customQueue.getName());
                return;
            } else
                locationField.setText(links.getFirst().getPath());

            linkTableUtils.changeQueues(selectedItem, location);
            try {
                DownloadUtils.onOfflineFieldsChanged(locationField, links.getFirst().getName(),
                        null, queueCombo, null, addBtn, openLocation, lastLocationCheck);
            } catch (DeniedException e) {
                errorLog(e);
            }
        });
        queueCombo.getSelectionModel().select(selectedQueue);
    }


    private void errorLog(Throwable err) {
        log.error(err.toString());
    }

    @Override
    public void initAfterStage() {
        updateTheme(stage.getScene());
        openLocation.setGraphic(new FontIcon());
        stage.widthProperty().addListener((_, _, n) -> linkTable.setPrefWidth(n.doubleValue() + 90));
        var logoPath = BitKip.getResource("icons/logo.png");
        if (logoPath != null) {
            var img = new Image(logoPath.toExternalForm());
            stage.getIcons().add(img);
        }
    }

    @Override
    public Stage getStage() {
        return stage;
    }

    @FXML
    private void onCancel() {
        stage.close();
    }

    @FXML
    private void onAdd() {
        var links = linkTableUtils.getLinks();
        var downloads = new ArrayList<>(createDownloads(links));
        Collections.reverse(downloads);
        DownloadsRepo.insertDownloads(downloads);
        mainTableUtils.addRows(downloads);
        stage.close();
    }


    private List<DownloadModel> createDownloads(List<LinkModel> links) {
        var list = new ArrayList<DownloadModel>();
        for (int i = 0; i < links.size(); i++) {
            var lm = links.get(i);
            var dm = new DownloadModel();
            if (credentials == null && authenticatedCheck.isSelected()
                    && !usernameField.getText().isBlank() && !passwordField.getText().isBlank())
                credentials = new Credentials(usernameField.getText(), passwordField.getText());
            dm.setCredentials(credentials);
            dm.setUri(lm.getUri());
            var fileName = lm.getName();
            var path = lm.getPath();
            if (path.endsWith(File.separator))
                dm.setFilePath(path + fileName);
            else
                dm.setFilePath(path + File.separator + fileName);
            dm.setProgress(0);
            dm.setName(fileName);
            dm.setSize(lm.getSize());
            dm.setChunks(lm.getChunks());
            dm.setAddDate(LocalDateTime.now());
            if (i == 0)
                dm.setAddToQueueDate(LocalDateTime.now());
            else
                dm.setAddToQueueDate(list.get(i - 1).getAddToQueueDate().plusSeconds(1));
            dm.setResumable(lm.getResumable());
            dm.setTurnOffMode(TurnOffMode.NOTHING);
            dm.setQueues(new CopyOnWriteArrayList<>(lm.getQueues()));
            dm.setDownloadStatus(DownloadStatus.Paused);
            list.add(dm);
        }
        return list;
    }

    @Override
    public void updateQueue() {
        linkTableUtils.updateQueues();
        initQueueCombo();
    }

    public void onNewQueue() {
        FxUtils.newQueueStage();
    }

    @FXML
    private void onSelectLocation(ActionEvent e) {
        var path = DownloadUtils.selectLocation(FxUtils.getStageFromEvent(e), true);
        if (path != null)
            locationField.setText(path);
//        DownloadUtils.handleError(() -> DownloadUtils.checkIfFileIsOKToSave(locationField.getText(),
//                null, null, addBtn, null, lastLocationCheck), null);
    }

    @FXML
    private void onLastLocationCheck() {
        if (lastLocationCheck.isSelected())
            locationField.setText(AppConfigs.lastSavedDir);
        else
            locationField.setText(DownloadUtils.determineLocation(links.getFirst().getName()));

    }

}
