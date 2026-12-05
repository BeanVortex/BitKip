package io.beanvortex.bitkip.controllers;

import io.beanvortex.bitkip.repo.DownloadsRepo;
import io.beanvortex.bitkip.utils.*;
import io.beanvortex.bitkip.config.AppConfigs;
import io.beanvortex.bitkip.config.observers.QueueObserver;
import io.beanvortex.bitkip.config.observers.QueueSubject;
import io.beanvortex.bitkip.controllers.interfaces.FXMLController;
import io.beanvortex.bitkip.models.DownloadModel;
import io.beanvortex.bitkip.models.DownloadStatus;
import io.beanvortex.bitkip.repo.QueuesRepo;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.kordamp.ikonli.javafx.FontIcon;

import java.net.URL;
import java.util.List;
import java.util.ResourceBundle;
import java.util.concurrent.atomic.AtomicReference;

import static io.beanvortex.bitkip.BitKip.getResource;
import static io.beanvortex.bitkip.config.AppConfigs.hostServices;
import static io.beanvortex.bitkip.config.AppConfigs.selectedQueue;
import static io.beanvortex.bitkip.utils.Defaults.ALL_DOWNLOADS_QUEUE;
import static io.beanvortex.bitkip.utils.ShortcutUtils.*;
import static io.beanvortex.bitkip.utils.ShortcutUtils.QUIT_KEY;


public class MainController implements FXMLController, QueueObserver {

    @FXML
    private TextField searchField;
    @FXML
    private TreeView<String> sideTree;
    @FXML
    private Button newDownloadBtn, menuFile, operationMenu, clearSearchBtn, logsBtn, installExBtn, aboutBtn;
    @FXML
    private TableView<DownloadModel> contentTable;
    @FXML
    private HBox toolbar;

    private Stage stage;
    private MainTableUtils mainTableUtils;

    @Override
    public void setStage(Stage stage) {
        this.stage = stage;
        initAfterStage();
    }


    @Override
    public Stage getStage() {
        return stage;
    }


    @Override
    public void initAfterStage() {
        updateTheme(stage.getScene());
        mainTableUtils = new MainTableUtils(contentTable);
        AppConfigs.mainTableUtils = mainTableUtils;
        mainTableUtils.tableInits();
        initSides();
        stage.widthProperty().addListener((_, _, n) -> {
            contentTable.setPrefWidth(n.doubleValue() + 90);
            toolbar.setPrefWidth(n.longValue());
        });
        stage.heightProperty().addListener((_, _, n) ->
                sideTree.setPrefHeight(n.doubleValue() - toolbar.getPrefHeight()));
        hideClearSearchBtn(true);


        newDownloadBtnInits();
        var logoPath = getResource("icons/logo.png");
        if (logoPath != null) {
            var img = new Image(logoPath.toExternalForm());
            stage.getIcons().add(img);
        }
        MenuUtils.initFileMenu(menuFile);
        MenuUtils.initOperationMenu(operationMenu);
        registerMenuShortcuts();
        logsBtn.setOnAction(_ -> FxUtils.newLogsStage());
        installExBtn.setOnAction(_ -> {
                    var result = FxUtils.showChoiceDialog("Installing Extension", "Choose browser",
                            "Which browser are you using?", "FireFox", "Chrome-based");
                    if (result != null){
                        if (result) {
                            hostServices.showDocument(AppConfigs.fireFoxExtensionURL);
                        } else
                            MoreUtils.downloadExtension();
                    }
                }
        );
        aboutBtn.setOnAction(_ -> FxUtils.newAboutStage());

        searchField.textProperty().addListener((_, _, n) -> {
            hideClearSearchBtn(n.isEmpty());
            if (n.length() < 3) {
                mainTableUtils.setDownloads(normalizeDownloadsList(selectedQueue.getDownloads()), true);
                return;
            }
            var foundItems = DownloadsRepo.searchLike(n, selectedQueue);
            mainTableUtils.setDownloads(normalizeDownloadsList(foundItems), true);
        });
    }

    private void registerMenuShortcuts() {
        var scene = contentTable.getScene();
        scene.getAccelerators().put(NEW_DOWNLOAD_KEY, () -> DownloadOpUtils.newDownload(true));
        scene.getAccelerators().put(NEW_BATCH_KEY, () -> DownloadOpUtils.newDownload(false));
        scene.getAccelerators().put(SETTINGS_KEY, () -> FxUtils.newSettingsStage(false, null));
        scene.getAccelerators().put(QUIT_KEY, Platform::exit);
        scene.getAccelerators().put(NEW_QUEUE_KEY, FxUtils::newQueueStage);
    }

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        newDownloadBtn.setGraphic(new FontIcon());
        clearSearchBtn.setGraphic(new FontIcon());
        StackPane.setAlignment(newDownloadBtn, Pos.BOTTOM_RIGHT);
    }

    private void initSides() {
        selectedQueue = QueuesRepo.findByName(ALL_DOWNLOADS_QUEUE, true);
        mainTableUtils.setDownloads(normalizeDownloadsList(selectedQueue.getDownloads()), true);
        var queues = QueueSubject.getQueues();
        if (queues.isEmpty())
            queues = QueuesRepo.getAllQueues(false, true);

        sideTree.focusedProperty().addListener(_ -> mainTableUtils.clearSelection());
        SideUtils.prepareSideTree(sideTree, queues, searchField);

    }

    private static List<DownloadModel> normalizeDownloadsList(List<DownloadModel> dms) {
        return dms.stream()
                .peek(dm -> {
                    dm.setDownloadStatus(DownloadStatus.Paused);
                    if (dm.getProgress() == 100)
                        dm.setDownloadStatus(DownloadStatus.Completed);
                })
                .toList();
    }

    private void newDownloadBtnInits() {
        var transition = new TranslateTransition(Duration.millis(300), newDownloadBtn);
        var scrollBar = new AtomicReference<>((ScrollBar) contentTable.lookup(".scroll-bar:vertical"));
        contentTable.addEventFilter(ScrollEvent.ANY, event -> {
            if (scrollBar.get() == null)
                scrollBar.set((ScrollBar) contentTable.lookup(".scroll-bar:vertical"));
            if (!scrollBar.get().isVisible()) {
                if (newDownloadBtn.getTranslateY() == 100)
                    newDownloadBtn.setTranslateY(0);
                return;
            }

            if (newDownloadBtn.getTranslateY() == 100 && event.getDeltaY() > 0) {
                transition.setFromY(100);
                transition.setToY(0);
                transition.play();
            }
            if (newDownloadBtn.getTranslateY() == 0 && event.getDeltaY() < 0) {
                transition.setFromY(0);
                transition.setToY(100);
                transition.play();
            }
        });
        stage.heightProperty().addListener((_, _, _) -> {
            var sb = (ScrollBar) contentTable.lookup(".scroll-bar:vertical");
            if (sb != null && !sb.isVisible()) {
                if (newDownloadBtn.getTranslateY() == 100)
                    newDownloadBtn.setTranslateY(0);
            }
        });
    }

    @FXML
    private void onClearSearchBtn() {
        searchField.setText("");
        hideClearSearchBtn(true);
    }

    private void hideClearSearchBtn(boolean hide) {
        clearSearchBtn.setVisible(!hide);
        clearSearchBtn.setManaged(!hide);
        clearSearchBtn.setDisable(hide);
    }


    @FXML
    private void onNewDownload() {
        DownloadOpUtils.newDownload(true);
    }

    @Override
    public void updateQueue() {
        var queues = QueueSubject.getQueues();
        if (queues.isEmpty())
            queues = QueuesRepo.getAllQueues(false, true);
        if (!queues.contains(selectedQueue))
            // when delete happens
            initSides();
        else
            // when add happens
            SideUtils.prepareSideTree(sideTree, queues, searchField);
        MenuUtils.initOperationMenu(operationMenu);
    }

}
