package io.beanvortex.bitkip.utils;


import io.beanvortex.bitkip.config.observers.ThemeObserver;
import io.beanvortex.bitkip.controllers.*;
import io.beanvortex.bitkip.controllers.interfaces.FXMLController;
import io.beanvortex.bitkip.models.*;
import io.beanvortex.bitkip.repo.QueuesRepo;
import io.beanvortex.bitkip.task.FileMoveTask;
import javafx.application.Platform;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Paint;
import javafx.stage.Stage;
import org.controlsfx.control.Notifications;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static io.beanvortex.bitkip.BitKip.getResource;
import static io.beanvortex.bitkip.config.AppConfigs.*;
import static io.beanvortex.bitkip.config.observers.QueueSubject.getQueueSubject;
import static io.beanvortex.bitkip.config.observers.ThemeSubject.getThemeSubject;
import static io.beanvortex.bitkip.utils.Defaults.staticQueueNames;

public class FxUtils {

    // these constants are used to prevent these stages to show more than 1
    private static final String ABOUT_STAGE = "About";
    private static final String LOGS_STAGE = "Log";
    private static final String SETTINGS_STAGE = "Settings";
    private static final Map<String, StageAndController> openStages = new LinkedHashMap<>();

    public static void newChangeCredentialsStage(ObservableList<DownloadModel> dms) {
        if (dms.isEmpty())
            return;
        FXMLLoader loader;
        Stage stage = new Stage();
        VBox root;
        try {
            loader = new FXMLLoader(getResource("fxml/changeCredentials.fxml"));
            root = loader.load();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        var scene = new Scene(root);
        stage.setScene(scene);
        stage.setMinWidth(root.getPrefWidth());
        stage.setMinHeight(root.getPrefHeight());
        stage.setTitle("Changing credentials for " + dms.size() + " downloads");
        var logoPath = getResource("icons/logo.png");
        if (logoPath != null)
            stage.getIcons().add(new Image(logoPath.toExternalForm()));
        ChangeCredentialsController controller = loader.getController();
        controller.setStage(stage);
        getThemeSubject().addObserver(controller, scene);
        stage.setOnCloseRequest(_ -> getThemeSubject().removeObserver(controller));
        controller.setDownloads(dms);
        stage.showAndWait();
    }

    record StageAndController(Stage stage, FXMLController controller) {

    }


    public static void startMainStage(Stage stage) {
        try {
            var loader = new FXMLLoader(getResource("fxml/main.fxml"));
            VBox root = loader.load();
            var scene = new Scene(root, stage.getWidth(), stage.getHeight());
            MainController controller = loader.getController();
            getQueueSubject().addObserver(controller);
            getThemeSubject().addObserver(controller, scene);
            stage.setScene(scene);
            stage.setMinWidth(root.getMinWidth());
            stage.setMinHeight(root.getMinHeight());
            controller.setStage(stage);
            stage.setTitle("BitKip");
            stage.show();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }


    public static Stage getStageFromEvent(ActionEvent e) {
        if (e.getSource() instanceof Node n
                && n.getScene().getWindow() instanceof Stage stage) {
            return stage;
        }
        return null;
    }

    public static void newDownloadStage(boolean isSingle, SingleURLModel urlModel) {
        FXMLLoader loader;
        Stage stage = new Stage();
        VBox root;
        try {
            loader = new FXMLLoader(getResource("fxml/newDownload.fxml"));
            root = loader.load();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        var scene = new Scene(root);
        stage.setScene(scene);
        stage.setMinWidth(root.getMinWidth());
        stage.setMinHeight(root.getMinHeight());
        stage.setWidth(root.getPrefWidth());
        stage.setHeight(root.getPrefHeight());
        stage.setTitle("New Download");
        NewDownloadController controller = loader.getController();
        controller.setStage(stage);
        getThemeSubject().addObserver(controller, scene);
        controller.setUrlModel(urlModel);
        controller.setIsSingle(isSingle);
        // onclose request has set in controller
        stage.show();
        stage.setAlwaysOnTop(true);
        stage.setAlwaysOnTop(false);
    }

    public static void newQueueStage() {
        FXMLLoader loader;
        Stage stage = new Stage();
        VBox root;
        try {
            loader = new FXMLLoader(getResource("fxml/newQueue.fxml"));
            root = loader.load();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        var logoPath = getResource("icons/logo.png");
        if (logoPath != null)
            stage.getIcons().add(new Image(logoPath.toExternalForm()));
        var scene = new Scene(root);
        stage.setScene(scene);
        stage.setMinWidth(root.getMinWidth());
        stage.setMinHeight(root.getMinHeight());
        stage.setTitle("New Queue");
        FXMLController controller = loader.getController();
        getThemeSubject().addObserver(controller, scene);
        controller.setStage(stage);
        stage.setOnCloseRequest(_ -> getThemeSubject().removeObserver(controller));
        stage.showAndWait();
    }

    public static void newAboutStage() {
        newOnceStageWindow(ABOUT_STAGE, "fxml/about.fxml", "About");
    }

    public static void newLogsStage() {
        newOnceStageWindow(LOGS_STAGE, "fxml/logs.fxml", "Logs");
    }

    public static void newOnceStageWindow(String key, String resource, String title) {
        if (checkOpened(key)) return;
        FXMLLoader loader;
        Stage stage = new Stage();
        VBox root;
        try {
            loader = new FXMLLoader(getResource(resource));
            root = loader.load();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        var scene = new Scene(root);
        stage.setScene(scene);
        stage.setMinWidth(root.getMinWidth());
        stage.setMinHeight(root.getMinHeight());
        stage.setTitle(title);
        var logoPath = getResource("icons/logo.png");
        if (logoPath != null)
            stage.getIcons().add(new Image(logoPath.toExternalForm()));
        FXMLController controller = loader.getController();
        getThemeSubject().addObserver(controller, scene);
        controller.setStage(stage);
        stage.setOnCloseRequest(_ -> {
            openStages.remove(key);
            getThemeSubject().removeObserver(controller);
        });
        stage.show();
        var stageAndController = new StageAndController(stage, controller);
        openStages.put(key, stageAndController);
    }

    public static void newSettingsStage(boolean isQueueSetting, QueueModel selectedQueue) {
        if (checkOpened(SETTINGS_STAGE)) {
            var val = openStages.get(SETTINGS_STAGE);
            ((SettingsController) val.controller()).setQueue(selectedQueue);
            return;
        }
        FXMLLoader loader;
        Stage stage = new Stage();
        VBox root;
        try {
            loader = new FXMLLoader(getResource("fxml/settings.fxml"));
            root = loader.load();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        var scene = new Scene(root);
        stage.setScene(scene);
        stage.setMinWidth(root.getMinWidth());
        stage.setMinHeight(root.getMinHeight());
        stage.setTitle("Settings");
        var logoPath = getResource("icons/logo.png");
        if (logoPath != null)
            stage.getIcons().add(new Image(logoPath.toExternalForm()));
        FXMLController controller = loader.getController();
        getThemeSubject().addObserver(controller, scene);
        controller.setStage(stage);
        if (isQueueSetting)
            ((SettingsController) controller).setQueue(selectedQueue);

        // stage onclose is in controller class
        stage.show();
        var stageAndController = new StageAndController(stage, controller);
        openStages.put(SETTINGS_STAGE, stageAndController);
    }


    private static boolean checkOpened(String key) {
        if (openStages.containsKey(key)) {
            var val = openStages.get(key);
            var stage = val.stage();
            stage.toFront();
            if (stage.isShowing())
                return true;
            else openStages.remove(key);
        }
        return false;
    }

    public static void newDetailsStage(DownloadModel dm) {
        FXMLLoader loader;
        var stage = new Stage();
        VBox root;
        try {
            loader = new FXMLLoader(getResource("fxml/details.fxml"));
            root = loader.load();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        var scene = new Scene(root);
        stage.setScene(scene);
        stage.setMinWidth(root.getMinWidth());
        stage.setMinHeight(root.getMinHeight());
        stage.setMaxWidth(root.getMaxWidth());
        stage.setMaxHeight(root.getMaxHeight());
        stage.setWidth(root.getPrefWidth());
        stage.setHeight(root.getPrefHeight());
        var end = dm.getName().length();
        if (end > 60)
            end = 60;
        stage.setTitle(dm.getName().substring(0, end));
        var logoPath = getResource("icons/logo.png");
        if (logoPath != null) {
            var img = new Image(logoPath.toExternalForm());
            stage.getIcons().add(img);
        }

        DetailsController controller = loader.getController();
        controller.setStage(stage);
        openDownloadings.add(controller);
        getThemeSubject().addObserver(controller, scene);
        controller.setDownloadModel(dm);
        stage.setOnCloseRequest(_ -> {
            openDownloadings.remove(controller);
            getThemeSubject().removeObserver(controller);
        });
        stage.show();
        stage.setAlwaysOnTop(true);
        stage.setAlwaysOnTop(false);
    }

    public static void newBatchListStage(List<LinkModel> links, Credentials credentials) {
        FXMLLoader loader;
        Stage stage = new Stage();
        VBox root;
        try {
            loader = new FXMLLoader(getResource("fxml/batchList.fxml"));
            root = loader.load();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        var scene = new Scene(root);
        stage.setScene(scene);
        stage.setMinWidth(root.getPrefWidth());
        stage.setMinHeight(root.getPrefHeight());
        stage.setTitle("Links");
        BatchList controller = loader.getController();
        getThemeSubject().addObserver(controller, scene);
        getQueueSubject().addObserver(controller);
        controller.setStage(stage);
        controller.setData(links);
        controller.setCredential(credentials);
        stage.setOnCloseRequest(_ -> {
            getThemeSubject().removeObserver(controller);
            getQueueSubject().removeObserver(controller);
        });
        stage.show();
        stage.setAlwaysOnTop(true);
        stage.setAlwaysOnTop(false);
    }


    public static void newRefreshStage(DownloadModel dm) {
        FXMLLoader loader;
        Stage stage = new Stage();
        VBox root;
        try {
            loader = new FXMLLoader(getResource("fxml/refreshLink.fxml"));
            root = loader.load();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        var scene = new Scene(root);
        stage.setScene(scene);
        stage.setMinWidth(root.getPrefWidth());
        stage.setMinHeight(root.getPrefHeight());
        stage.setTitle("Refreshing URL");
        var logoPath = getResource("icons/logo.png");
        if (logoPath != null)
            stage.getIcons().add(new Image(logoPath.toExternalForm()));
        RefreshController controller = loader.getController();
        controller.setStage(stage);
        getThemeSubject().addObserver(controller, scene);
        stage.setOnCloseRequest(_ -> getThemeSubject().removeObserver(controller));
        controller.setDownload(dm);
        stage.showAndWait();
    }

    public static boolean prepareToMoveFilesForQueues(List<DownloadModel> downloads, QueueModel desQueue, String newPath) {
        var downloadsHasFolder = downloads.stream().filter(dm ->
                !dm.getQueues().stream().filter(QueueModel::hasFolder).toList().isEmpty()
        ).toList();

        if (downloadsHasFolder.isEmpty()) {
            if (desQueue != null) {
                if (!desQueue.hasFolder())
                    return false;

                if (!desQueue.hasFolder() && !staticQueueNames.contains(desQueue.getName()))
                    return false;
            } else return false;
        }
        if (desQueue != null && !desQueue.hasFolder())
            return false;

        return askFileMovement(newPath);
    }

    private static boolean askFileMovement(String newPath) {
        var yes = new ButtonType("Yes", ButtonBar.ButtonData.YES);
        var no = new ButtonType("No", ButtonBar.ButtonData.NO);
        var alert = new Alert(Alert.AlertType.CONFIRMATION,
                "Would you also like to move download files to the new location under:\n" + newPath, yes, no);
        alert.setTitle("Confirmation");
        alert.setHeaderText("Move files?");
        return showAlert(yes, no, alert);
    }

    public static boolean prepareToRemoveFilesFromQueues(DownloadModel dm, String newPath) {
        if (dm.getQueues().isEmpty())
            dm.setQueues(new CopyOnWriteArrayList<>(QueuesRepo.findQueuesOfADownload(dm.getId(), false, false)));
        var doesTheThirdQueueDoesntHaveFolder = dm.getQueues().stream()
                .filter(qm -> !staticQueueNames.contains(qm.getName()))
                .noneMatch(QueueModel::hasFolder);
        if (doesTheThirdQueueDoesntHaveFolder)
            return false;
        return askFileMovement(newPath);
    }


    public static boolean askWarning(String header, String content) {
        var yes = new ButtonType("Yes", ButtonBar.ButtonData.YES);
        var no = new ButtonType("No", ButtonBar.ButtonData.NO);
        return askWarning("Are you sure?", header, content, yes, no);
    }

    public static boolean askRed(String header, String content) {
        var yes = new ButtonType("Yes", ButtonBar.ButtonData.YES);
        var no = new ButtonType("No", ButtonBar.ButtonData.NO);
        return askRed("Caution", header, content, yes, no);
    }

    public static boolean askRed(String title, String header, String content, ButtonType primary, ButtonType secondary) {
        return askWithDialog(Alert.AlertType.ERROR, title, header, content, primary, secondary);
    }

    public static boolean askWarning(String title, String header, String content, ButtonType primary, ButtonType secondary) {
        return askWithDialog(Alert.AlertType.WARNING, title, header, content, primary, secondary);
    }


    public static Boolean showChoiceDialog(String title, String header, String content,
                                           String option1, String option2) {
        var dialog = new Alert(Alert.AlertType.CONFIRMATION);
        dialog.setTitle(title);
        dialog.setHeaderText(header);
        dialog.setContentText(content);

        var btn1 = new ButtonType(option1, ButtonBar.ButtonData.OTHER);
        var btn2 = new ButtonType(option2, ButtonBar.ButtonData.OTHER);
        dialog.getButtonTypes().setAll(btn1, btn2, ButtonType.CANCEL);

        var cancelBtn = dialog.getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelBtn.setVisible(false);
        cancelBtn.setManaged(false);

        var stage = (Stage) dialog.getDialogPane().getScene().getWindow();
        ThemeObserver.updateThemeNotObserved(stage.getScene());
        var logoPath = getResource("icons/logo.png");
        if (logoPath != null)
            stage.getIcons().add(new Image(logoPath.toExternalForm()));

        var result = dialog.showAndWait().orElse(ButtonType.CANCEL);
        if (result == btn1) return true;
        if (result == btn2) return false;
        return null;
    }

    public static boolean askWithDialog(Alert.AlertType alertType, String title, String header, String content,
                                        ButtonType primary, ButtonType secondary) {
        Alert alert;
        if (secondary == null)
            alert = new Alert(alertType, content, primary);
        else
            alert = new Alert(alertType, content, primary, secondary);
        alert.setTitle(title);
        alert.setHeaderText(header);
        return showAlert(primary, secondary, alert);
    }

    private static boolean showAlert(ButtonType yes, ButtonType no, Alert alert) {
        var stage = (Stage) alert.getDialogPane().getScene().getWindow();
        ThemeObserver.updateThemeNotObserved(stage.getScene());
        var logoPath = getResource("icons/logo.png");
        if (logoPath != null)
            stage.getIcons().add(new Image(logoPath.toExternalForm()));
        var res = alert.showAndWait();
        return res.orElse(no) == yes;
    }

    public static boolean askForPassword(String header, String content) {
        var dialog = new Dialog<String>();
        dialog.setTitle("Set Password");
        dialog.setHeaderText(header);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);

        var pwd = new PasswordField();
        pwd.setPromptText("System password");
        var contentLabel = new Label();
        contentLabel.setText(content);
        contentLabel.setWrapText(true);
        var container = new VBox();
        container.setStyle("-fx-padding: 10");
        container.setAlignment(Pos.CENTER_LEFT);
        container.setSpacing(10);
        container.getChildren().addAll(contentLabel, pwd);
        dialog.getDialogPane().setContent(container);
        dialog.setResultConverter(dialogButton -> {
            if (dialogButton == ButtonType.OK) {
                if (pwd.getText().isBlank())
                    return null;
                return pwd.getText();
            }
            return null;
        });

        var logoPath = getResource("icons/logo.png");
        if (logoPath != null)
            ((Stage) dialog.getDialogPane().getScene().getWindow()).getIcons().add(new Image(logoPath.toExternalForm()));
        var result = dialog.showAndWait();
        if (result.isPresent()) {
            userPassword = result.get();
            log.info("Password set");
            return true;
        }
        return false;
    }

    public static boolean askForShutdown(TurnOffMode turnOffMode) {
        var dialog = new Dialog<ButtonType>();
        dialog.setTitle("Your computer is about to " + turnOffMode);
        dialog.setHeaderText("Queue/Download has finished and scheduled to " + turnOffMode);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.APPLY, ButtonType.CANCEL);

        var countDownLbl = new Label();
        var service = Executors.newCachedThreadPool();
        service.submit(() -> {
            try {
                for (int i = 10; i >= 0; i--) {
                    var finalI = i;
                    Platform.runLater(() -> countDownLbl.setText(String.valueOf(finalI)));
                    Thread.sleep(1000);
                }
                Platform.runLater(() -> {
                    dialog.setResult(ButtonType.APPLY);
                    dialog.close();
                });
            } catch (InterruptedException ignore) {
            }
        });
        dialog.setOnCloseRequest(_ -> service.shutdownNow());
        var container = new VBox();
        container.setAlignment(Pos.CENTER);
        container.setStyle("-fx-padding: 10");
        container.setSpacing(10);
        countDownLbl.setTextFill(Paint.valueOf("#F44336"));
        container.setStyle("-fx-font-size: 18; -fx-font-weight: bold");
        container.getChildren().addAll(countDownLbl);
        dialog.getDialogPane().setContent(container);

        var logoPath = getResource("icons/logo.png");
        var stage = (Stage) dialog.getDialogPane().getScene().getWindow();
        if (logoPath != null)
            stage.getIcons().add(new Image(logoPath.toExternalForm()));
        stage.setAlwaysOnTop(true);
        var result = dialog.showAndWait();
        return result.isPresent() && result.get() == ButtonType.APPLY;
    }

    public static void showUpdateDialog(UpdateModel updateModel) {
        var dialog = new Dialog<String>();
        dialog.setTitle("New Update Available: " + updateModel.version());
        dialog.setHeaderText(updateModel.description().header());
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK);

        var nodes = new ArrayList<Node>();
        nodes.add(new Label(String.join("\n", updateModel.description().features())));
        updateModel.assets().forEach(asset -> {
            var link = new Hyperlink();
            if (asset.size().isBlank())
                link.setText(asset.title());
            else
                link.setText(asset.title() + " / " + asset.size());
            link.setOnAction(_ -> {
                setClipboard(asset.link());
                newDownloadStage(true, null);
                dialog.close();
            });
            nodes.add(link);
        });

        var container = new VBox();
        container.setAlignment(Pos.CENTER_LEFT);
        container.setStyle("-fx-padding: 10");
        container.setSpacing(10);
        container.getChildren().addAll(nodes);
        dialog.getDialogPane().setContent(container);
        var logoPath = getResource("icons/logo.png");
        var stage = ((Stage) dialog.getDialogPane().getScene().getWindow());
        if (logoPath != null)
            stage.getIcons().add(new Image(logoPath.toExternalForm()));
        ThemeObserver.updateThemeNotObserved(stage.getScene());
        dialog.showAndWait();
    }

    public static void setClipboard(String value) {
        if (value == null || value.isBlank())
            return;
        var clip = Clipboard.getSystemClipboard();
        var content = new ClipboardContent();
        content.putString(value);
        clip.setContent(content);
        Notifications.create()
                .title("Copied to clipboard")
                .text(value)
                .showInformation();
        log.info("Clipboard set : {}", content);
    }

    public static void setClipboard(List<DownloadModel> dms) {
        if (dms == null || dms.isEmpty())
            return;
        var clip = Clipboard.getSystemClipboard();
        var content = new ClipboardContent();
        var str = new StringBuilder();
        dms.forEach(d -> str.append(d.getUri()).append("\n"));
        content.putString(str.toString());
        clip.setContent(content);
        Notifications.create()
                .title("Copied to Clipboard")
                .text("Links copied")
                .showInformation();
        log.info("Clipboard set : {}", content);
    }

    public static void pasteClipboard() {
        var clipboard = Clipboard.getSystemClipboard();
        var links = new ArrayList<String>();
        if (!clipboard.hasString())
            return;
        var text = clipboard.getString();
        if (text == null || text.isBlank())
            return;

        var lines = text.split("\\R");  // \R = any line terminator (\n, \r\n, \r)
        for (var line : lines) {
            var trimmed = line.trim();
            if (trimmed.isEmpty())
                continue;
            if (!isUrl(trimmed)) {
                Notifications.create()
                        .title("Invalid URL exists")
                        .text(trimmed)
                        .showError();
                return;
            }
            links.add(trimmed);
        }
        log.info("Pasted from Clipboard: {}", text);
        FxUtils.newBatchListStage(BatchURLModel.convertToLinks(new BatchURLModel(links)), null);
    }

    private static boolean isUrl(String s) {
        try {
            var uri = new URI(s);
            return uri.isAbsolute()
                    && uri.getScheme() != null
                    && (uri.getScheme().equalsIgnoreCase("http")
                    || uri.getScheme().equalsIgnoreCase("https"));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    public static void fileTransferDialog(FileMoveTask fileMoveTask) {
        var dialog = new Dialog<Boolean>();
        dialog.setTitle("Moving files");
        dialog.setHeaderText("Moving files...");
        var progressBar = new ProgressBar();
        progressBar.setPrefWidth(180);
        var contentLabel = new Label();
        contentLabel.setText("Moving files from \n" + fileMoveTask.getPrevPath() + "\nto\n" + fileMoveTask.getNextPath());
        var container = new VBox();
        contentLabel.setWrapText(true);
        container.setStyle("-fx-padding: 10");
        container.setPrefWidth(200);
        container.setSpacing(10);
        container.setAlignment(Pos.CENTER_LEFT);
        container.getChildren().addAll(contentLabel, progressBar);
        dialog.getDialogPane().setContent(container);

        var logoPath = getResource("icons/logo.png");
        var stage = ((Stage) dialog.getDialogPane().getScene().getWindow());
        if (logoPath != null)
            stage.getIcons().add(new Image(logoPath.toExternalForm()));
        ThemeObserver.updateThemeNotObserved(stage.getScene());
        fileMoveTask.progressProperty().addListener((_, _, n) -> {
            progressBar.setProgress(n.doubleValue());
            if (n.doubleValue() == 1) {
                dialog.setResult(true);
                dialog.hide();
            }
        });
        dialog.show();
    }

    public static boolean showFailedToStart(String header, String content) {
        var dialog = new Dialog<String>();
        dialog.setTitle("Failed to start server");
        dialog.setHeaderText(header);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.APPLY, ButtonType.CANCEL);

        var portField = new TextField();
        Validations.validateIntInputCheck(portField, (long) serverPort, 0, null);
        portField.setText(String.valueOf(serverPort));
        var contentLabel = new Label();
        contentLabel.setText(content);
        contentLabel.setWrapText(true);
        var container = new VBox();
        container.setAlignment(Pos.CENTER_LEFT);
        container.setStyle("-fx-padding: 10");
        container.setSpacing(10);
        container.getChildren().addAll(contentLabel, portField);
        dialog.getDialogPane().setContent(container);
        dialog.setResultConverter(dialogButton -> {
            if (dialogButton == ButtonType.APPLY) {
                if (portField.getText().isBlank())
                    return null;
                return portField.getText();
            }
            return null;
        });

        var logoPath = getResource("icons/logo.png");
        if (logoPath != null)
            ((Stage) dialog.getDialogPane().getScene().getWindow()).getIcons().add(new Image(logoPath.toExternalForm()));
        var result = dialog.showAndWait();
        if (result.isPresent()) {
            var port = result.get();
            serverPort = Integer.parseInt(port);
            IOUtils.saveConfigs();
            log.info("Port set to: {}", port);
        }
        return true;
    }
}