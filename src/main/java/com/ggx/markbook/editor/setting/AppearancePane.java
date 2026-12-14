package com.ggx.markbook.editor.setting;

import com.ggx.markbook.options.Options;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.layout.GridPane;

import java.awt.*;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;

public class AppearancePane {

    private Tab fontTab;
    private final ObservableList<Integer> fontSize=
            FXCollections.observableArrayList(
                    8, 9, 10, 12, 14, 16, 18, 20, 22, 24, 26, 28);

    public AppearancePane(){
        fontTab =new Tab("Appearance");
        fontTab.closableProperty().setValue(false);
        ScrollPane scrollPane=new ScrollPane();
        try {
            GridPane gridPane=FXMLLoader.load(ClassLoader.getSystemResource("fxml/appearancePane.fxml"));

            @SuppressWarnings("unchecked")
            ComboBox<String> fontFamilyBox = (ComboBox<String>) gridPane.lookup("#fonts");
            fontFamilyBox.setValue(Options.getFontFamily());
            CompletableFuture.supplyAsync(()-> GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames())
                    .thenAccept(strings -> Platform.runLater(()-> {
                        fontFamilyBox.setItems(FXCollections.observableArrayList(strings));
                    }));
            @SuppressWarnings("unchecked")
            ComboBox<Integer> fontSizeBox = (ComboBox<Integer>) gridPane.lookup("#fontSize");
            fontSizeBox.setItems(fontSize);
            fontSizeBox.setValue(Options.getFontSize());
            Button save = (Button) gridPane.lookup("#save");
            save.setOnMouseClicked(event -> {
                Options.setFontSize(fontSizeBox.getSelectionModel().getSelectedItem());
                Options.setFontFamily(fontFamilyBox.getSelectionModel().getSelectedItem());
            });

            scrollPane.setContent(gridPane);
        } catch (IOException e) {
            e.printStackTrace();
        }
        fontTab.setContent(scrollPane);
    }

    public Tab getFontTab() {
        return fontTab;
    }
}
