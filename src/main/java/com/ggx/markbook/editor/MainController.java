package com.ggx.markbook.editor;

import com.ggx.markbook.Main;
import com.ggx.markbook.editor.setting.SettingsPane;
import com.ggx.markbook.editor.wysiwyg.MarkdownHtmlExporter;
import com.ggx.markbook.editor.wysiwyg.WysiwygEditorPane;
import com.ggx.markbook.editor.wysiwyg.WysiwygFindBar;
import com.ggx.markbook.fileos.FileMonitor;
import com.ggx.markbook.interfaces.TreeListAction;
import com.ggx.markbook.options.Options;
import com.ggx.markbook.utils.FileUtil;
import com.ggx.markbook.widget.RatioSplitPane;
import com.ggx.markbook.widget.TextFieldTreeCellImpl;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import org.reactfx.Change;
import org.reactfx.EventStreams;

import java.io.*;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainController implements Initializable, TreeListAction, Runnable {

    @FXML
    public StackPane root;
    @FXML
    public BorderPane rootPane;
    @FXML
    public TreeView<File> treeView;
    @FXML
    public StackPane fileContainer;
    @FXML
    public RatioSplitPane splitePane;
    @FXML
    public VBox jfxHamburger;
    @FXML
    public StackPane leftBtn;
    @FXML
    public Label title;
    @FXML
    public BorderPane leftPane;
    @FXML
    public Button openFolderButton;
    @FXML
    public Label welcomeSubtitle;
    @FXML
    public BorderPane rightPane;
    @FXML
    public ToggleGroup toggle;
    @FXML
    public HBox toggleContainer;
    @FXML
    public MenuItem save;
    @FXML
    public ToolBar titleBar;
    @FXML
    public MenuItem findAction;
    @FXML
    public BorderPane editorContainer;
    @FXML
    public MenuItem pasteAction;
    @FXML
    public MenuItem copyAction;
    @FXML
    public MenuItem cutAction;
    @FXML
    public MenuItem editorAction;
    @FXML
    public MenuItem sourceAction;
    @FXML
    public MenuItem previewAction;
    @FXML
    public ListView<WysiwygEditorPane.Heading> outLine;


    private final Image folderIcon = new Image(ClassLoader.getSystemResourceAsStream("icons/folder_16.png"));
    private final Image fileIcon = new Image(ClassLoader.getSystemResourceAsStream("icons/file_16.png"));

    private File currentFile;

    private WysiwygEditorPane editor;
    private WysiwygFindBar findBar;
    private FooterPane footerPane;
    private SettingsPane settingsPane;


    @Override
    public void initialize(URL location, ResourceBundle resources) {
        editor = new WysiwygEditorPane();
        findBar = new WysiwygFindBar();
        findBar.attach(editor);
        footerPane = new FooterPane(editor.coordinateProperty());
        rootPane.setBottom(footerPane.getNode());

        editorContainer.setTop(findBar.getNode());
        // 欢迎页是 fileContainer 的第 0 个子节点，编辑器叠在其上
        fileContainer.getChildren().add(editor.getNode());
        editor.getNode().setVisible(false);


        treeView.setShowRoot(true);
        treeView.setEditable(false);
        treeView.setCellFactory(param -> new TextFieldTreeCellImpl(this));
        String oldFilePath = Options.getLastFilePath();
        if (oldFilePath != null) {
            File dir = new File(oldFilePath);
            if (dir.exists() && dir.isDirectory()) {
                openWorkspace(dir, false);
            }
        }
        // 首次启动（或上次的工作区已不存在）时不显示空文件树，
        // 让欢迎页占满窗口，由「打开文件夹」引导用户建立工作区。
        if (!hasWorkspace()) {
            splitePane.getItems().remove(leftPane);
        } else {
            splitePane.setRatio(SIDEBAR_DIVIDER);
        }
        openFolderButton.setVisible(!hasWorkspace());
        openFolderButton.setManaged(!hasWorkspace());
        updateWelcomeText();
        jfxHamburger.setMaxSize(20, 10);

        EventStreams.changesOf(toggle.selectedToggleProperty()).subscribe(this::changeEditorView);

        // 大纲用虚拟化 ListView：几千个标题时也只创建可见单元格，
        // 之前一次性为所有标题建 Hyperlink，大文档光建大纲就要好几秒。
        outLine.setCellFactory(list -> new ListCell<>() {
            private final Hyperlink link = new Hyperlink();

            {
                link.getStyleClass().add("hyperlink");
                link.setOnAction(event -> {
                    WysiwygEditorPane.Heading heading = getItem();
                    if (heading != null) {
                        editor.jumpToLine(heading.line());
                    }
                });
            }

            @Override
            protected void updateItem(WysiwygEditorPane.Heading heading, boolean empty) {
                super.updateItem(heading, empty);
                if (empty || heading == null) {
                    setGraphic(null);
                } else {
                    link.setText("  ".repeat(Math.max(0, heading.level() - 1)) + heading.text());
                    setGraphic(link);
                }
            }
        });
        outLine.setItems(editor.headings());
    }

    private void changeEditorView(Change<Toggle> toggleChange) {
        if (toggleChange.getNewValue() == null) {
            return;
        }
        RadioButton rb = (RadioButton) toggleChange.getNewValue();
        // 统一为单栏布局，右侧不再放 WebView 预览
        rightPane.setRight(null);
        rightPane.setCenter(editorContainer);
        switch (rb.getId()) {
            case "editor" -> {
                // 所见即所得
                editor.setEditable(true);
                editor.setSourceMode(false);
            }
            case "source" -> {
                // 源码模式：带语法高亮的纯文本
                editor.setSourceMode(true);
                editor.setEditable(true);
            }
            default -> {
            }
        }
    }

    private void searchFile(File fileOrDir, TreeItem<File> rootItem) {
        File[] list = fileOrDir.listFiles();
        if (list == null) {
            return;
        }
        Consumer<File> consumer = f -> {
            TreeItem<File> item = new TreeItem<>(f);
            if (f.isDirectory()) {
                ImageView iv = new ImageView(folderIcon);
                iv.setSmooth(true);
                iv.setViewport(new Rectangle2D(0, 0, 16, 16));
                item.setGraphic(iv);
                rootItem.getChildren().add(item);
                searchFile(f, item);
            } else {
                item.setGraphic(new ImageView(fileIcon));
                rootItem.getChildren().add(item);
            }
        };
        Arrays.stream(list).filter(f -> !f.isHidden() && f.isDirectory()).sorted().forEach(consumer);
        Arrays.stream(list).filter(f -> !f.isHidden() && f.isFile()).sorted().forEach(consumer);
    }

    @FXML
    public void doBack() {
        // 没有工作区时左栏本来就不显示，避免拉出一个空文件树。
        if (!hasWorkspace() && !splitePane.getItems().contains(leftPane)) {
            return;
        }
        int size = splitePane.getItems().size();
        if (size > 1) {
            splitePane.getItems().remove(0);
        } else {
            splitePane.getItems().add(0, leftPane);
            splitePane.setRatio(SIDEBAR_DIVIDER);
        }
        updateWelcomeText();

    }

    /** 侧边栏分隔条位置（占窗口宽度的比例） */
    private static final double SIDEBAR_DIVIDER = 0.18;

    private boolean hasWorkspace() {
        return treeView.getRoot() != null;
    }

    /**
     * 加载工作区目录：建树、挂监听，并确保左栏可见。
     *
     * @param dir       工作区目录
     * @param remember  是否记住为上次打开的工作区
     */
    private void openWorkspace(File dir, boolean remember) {
        if (remember) {
            Options.setLastFilePath(dir.getAbsolutePath());
        }
        ImageView iv = new ImageView(folderIcon);
        iv.setSmooth(true);
        iv.setViewport(new Rectangle2D(0, 0, 16, 16));
        TreeItem<File> rootTree = new TreeItem<>(dir, iv);
        searchFile(dir, rootTree);
        treeView.setRoot(rootTree);
        rootTree.setExpanded(true);

        FileMonitor.get().stopWatch();
        FileMonitor.get().addWatchFile(dir);
        FileMonitor.get().setListener(this);
        FileMonitor.get().watch();

        showSidebar();
    }

    /** 把左栏放回 SplitPane，并恢复默认宽度比例。 */
    private void showSidebar() {
        if (!splitePane.getItems().contains(leftPane)) {
            splitePane.getItems().add(0, leftPane);
        }
        splitePane.setRatio(SIDEBAR_DIVIDER);
        openFolderButton.setVisible(false);
        openFolderButton.setManaged(false);
        updateWelcomeText();
    }

    /** 欢迎页文案跟随工作区与侧边栏状态，避免提示用户去看不见的东西。 */
    private void updateWelcomeText() {
        if (!splitePane.getItems().contains(leftPane)) {
            welcomeSubtitle.setText(hasWorkspace()
                    ? "点击左上角按钮展开文件树，选择一个 Markdown 文件"
                    : "打开一个文件夹作为工作区，开始写作");
        } else {
            welcomeSubtitle.setText("从左侧文件树里选择一个 Markdown 文件，开始写作");
        }
    }

    @Override
    public void openFile(File file) {
        if (!file.exists()) {
            return;
        }
        if (currentFile == file) {
            return;
        }
        String fileName=file.getName();

        if(!fileName.endsWith("txt")&&
                !fileName.endsWith("md")&&
                !fileName.endsWith("html")){
            showError("暂不支持打开此文件");
            return;
        }
        currentFile = file;
        editor.setBaseDir(file.toPath().toAbsolutePath().getParent());
        initOpenFile();
        changeTextType(file);
        rootPane.setCursor(Cursor.WAIT);
        showEditor(true);
        CompletableFuture.supplyAsync(() -> {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new FileReader(file))) {
                br.lines().map(s -> s + "\n").forEach(sb::append);
            } catch (IOException e) {
                e.printStackTrace();
                return "";
            }
            return sb.toString();
        }).thenAccept(s -> Platform.runLater(() -> {
            editor.setNewFileContent(s);
            rootPane.setCursor(Cursor.DEFAULT);
        }));
    }

    /** 切换编辑器可见性；欢迎页在未打开文件时显示。 */
    private void showEditor(boolean visible) {
        editor.getNode().setVisible(visible);
        editor.getNode().setManaged(visible);
        if (fileContainer.getChildren().size() > 1) {
            Node welcome = fileContainer.getChildren().get(0);
            welcome.setVisible(!visible);
            welcome.setManaged(!visible);
        }
    }

    @Override
    public void deleteFile(File file) {
        if (currentFile == file) {
            title.setGraphic(null);
            title.setText(null);
            showEditor(false);
            currentFile = null;
            deleteFileAction();
        }
    }

    @Override
    public void deleteDir(TreeItem<File> item, File file) {
        // TODO: 2017/12/28 弹出Dialog 确认删除目录
        if (file == null || !file.exists()) {
            return;
        }
        boolean deletingOpenFile = currentFile != null && isSameOrChild(currentFile, file);
        if (!FileUtil.deleteDir(file)) {
            return;
        }
        if (deletingOpenFile) {
            title.setGraphic(null);
            title.setText(null);
            showEditor(false);
            currentFile = null;
            deleteFileAction();
        }
        if (item == treeView.getRoot() || item.getParent() == null) {
            closeWorkspace();
        } else {
            item.getParent().getChildren().remove(item);
        }
    }

    /** 判断文件是否就是该目录，或位于该目录之下。 */
    private static boolean isSameOrChild(File file, File dir) {
        Path child = file.toPath().toAbsolutePath().normalize();
        Path parent = dir.toPath().toAbsolutePath().normalize();
        return child.startsWith(parent);
    }

    /** 删除工作区根目录后回到欢迎页，并停止对已删除目录的监听。 */
    private void closeWorkspace() {
        FileMonitor.get().stopWatch();
        treeView.setRoot(null);
        if (splitePane.getItems().contains(leftPane)) {
            splitePane.getItems().remove(leftPane);
        }
        openFolderButton.setVisible(true);
        openFolderButton.setManaged(true);
        updateWelcomeText();
    }

    @Override
    public void modifyFile(File file) {
        currentFile = file;
        changeTextType(file);
    }


    @FXML
    public void openDir() {
        DirectoryChooser chooser = new DirectoryChooser();
        File dir = chooser.showDialog(Main.get());
        if (dir != null && dir.exists()) {
            clear();
            openWorkspace(dir, true);
        }

    }

    @FXML
    public void createDir() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Save dir");
        File dir = fileChooser.showSaveDialog(Main.get());
        if (!dir.exists()) {
            if (dir.mkdir()) {
                clear();
                openWorkspace(dir, true);
            } else {
                Alert error = new Alert(Alert.AlertType.ERROR);
                error.setContentText("工作空间创建失败.");
                error.initOwner(Main.get());
                error.show();
            }
        }
    }

    @FXML
    public void exitApp() {
        if (currentFile != null && currentFile.exists()) {
            editor.saveFile(currentFile);
        }
        Main.get().close();
        Platform.exit();
    }

    @FXML
    public void aboutAction() {
        Alert about = new Alert(Alert.AlertType.INFORMATION);
        about.initOwner(Main.get());
        about.setTitle("About");
        about.setHeaderText("About Editor");
        about.setContentText("完全开源的MarkDown编辑器，仅供学习使用。\n\ncopyright © 2018-2020 Ggx");
        about.showAndWait();
    }

    @FXML
    public void onSaveAction() {
        if (currentFile != null && currentFile.exists()) {
            editor.saveFile(currentFile);
        }
    }

    private void initOpenFile() {
        save.setDisable(false);
        findAction.setDisable(false);
        cutAction.setDisable(false);
        copyAction.setDisable(false);
        pasteAction.setDisable(false);
        editorAction.setDisable(false);
        sourceAction.setDisable(false);
        previewAction.setDisable(false);
        titleBar.setVisible(true);
        titleBar.setManaged(true);
        toggleContainer.setVisible(true);
        footerPane.showCoordinate(true);
        footerPane.showTextType(true);
    }

    private void deleteFileAction() {
        save.setDisable(true);
        findAction.setDisable(true);
        cutAction.setDisable(true);
        copyAction.setDisable(true);
        pasteAction.setDisable(true);
        editorAction.setDisable(true);
        sourceAction.setDisable(true);
        previewAction.setDisable(true);
        titleBar.setVisible(false);
        titleBar.setManaged(false);
        toggleContainer.setVisible(false);
        footerPane.showCoordinate(false);
        footerPane.showTextType(false);
    }

    //关闭面板并清理一些东西
    private void clear() {
        showEditor(false);
        currentFile = null;
        deleteFileAction();
        title.setText(null);
        title.setGraphic(null);
    }

    private void changeTextType(File file) {
        footerPane.setTextType(FooterPane.TextType.None);
        title.setText(FileUtil.prefixName(file) + " " + DateFormat.getDateInstance(DateFormat.DEFAULT, Locale.CHINESE).format(file.lastModified()));
        if (file.getName().endsWith(".md")) {
            title.setGraphic(new ImageView(new Image(ClassLoader.getSystemResourceAsStream("icons/md_24.png"))));
            footerPane.setTextType(FooterPane.TextType.MarkDown);
        } else {
            title.setGraphic(new ImageView(new Image(ClassLoader.getSystemResourceAsStream("icons/txt_24.png"))));
            footerPane.setTextType(FooterPane.TextType.Text);
        }
    }

    @FXML
    public void openFind() {
        if (currentFile == null) {
            return;
        }
        findBar.show();
    }

    @FXML
    public void changeEditor() {
        if (currentFile == null) {
            return;
        }
        toggle.selectToggle(toggle.getToggles().get(0));
    }

    @FXML
    public void changeSource() {
        if (currentFile == null) {
            return;
        }
        toggle.selectToggle(toggle.getToggles().get(1));
    }

    /** 阅读模式：渲染排版但不接受编辑。不占分段控件，只从菜单进入。 */
    @FXML
    public void changePreview() {
        if (currentFile == null) {
            return;
        }
        editor.setSourceMode(false);
        editor.setEditable(false);
        // 阅读模式不属于任何一个分段：清空选中态，
        // 这样再点任一分段都会触发变更事件，不会卡在只读出不来。
        toggle.selectToggle(null);
    }

    @FXML
    public void openSettings() {
        if (settingsPane == null) {
            settingsPane = new SettingsPane();
        }
        settingsPane.showSettings();

    }

    @FXML
    public void onCut() {
        if (currentFile == null) {
            return;
        }
        editor.cut();
    }

    @FXML
    public void onCopy() {
        if (currentFile == null) {
            return;
        }
        editor.copy();
    }

    @FXML
    public void onPaste() {
        if (currentFile == null) {
            return;
        }
        editor.paste();
    }


    @Override
    public void run() {
        TreeItem<File> rootTree = treeView.getRoot();
        if (rootTree == null) {
            return;
        }
        File dir = rootTree.getValue();
        if (dir == null || !dir.isDirectory()) {
            Platform.runLater(this::closeWorkspace);
            return;
        }
        ImageView iv = new ImageView(folderIcon);
        iv.setSmooth(true);
        iv.setViewport(new Rectangle2D(0, 0, 16, 16));
        TreeItem<File> root = new TreeItem<>(dir, iv);
        searchFile(dir, root);
        Platform.runLater(() -> {
            treeView.setRoot(root);
            root.setExpanded(true);
        });
        FileMonitor.get().stopWatch();
        FileMonitor.get().addWatchFile(dir);
        FileMonitor.get().setListener(this);
        FileMonitor.get().watch();
    }

    @FXML
    public void onCatalog() {
        if (treeView.isVisible()) {
            return;
        }
        outLine.setManaged(false);
        outLine.setVisible(false);
        treeView.setManaged(true);
        treeView.setVisible(true);
    }

    @FXML
    public void onOutLine() {

        if (!outLine.isVisible()) {
            treeView.setManaged(false);
            treeView.setVisible(false);
            outLine.setManaged(true);
            outLine.setVisible(true);
        }
    }

    @FXML
    public void export2HTML(ActionEvent actionEvent) {
        if (currentFile == null) {
            showError("请选择并打开一个要导出md文件");
            return;
        }
        DirectoryChooser directoryChooser = new DirectoryChooser();
        directoryChooser.setTitle("Save HTML");
        File dir = directoryChooser.showDialog(Main.get());
        if (dir == null) {
            return;
        }
        if (!dir.exists() && !dir.mkdirs()) {
            showError("文件夹创建失败");
            return;
        }
        String name = currentFile.getName();
        String baseName = name.contains(".")
                ? name.substring(0, name.lastIndexOf('.'))
                : name;
        File htmlFile = new File(dir, baseName + ".html");
        String markdown = editor.getMarkDownText();
        Path sourceDir = currentFile.toPath().toAbsolutePath().getParent();

        rootPane.setCursor(Cursor.WAIT);
        CompletableFuture.runAsync(() -> {
            // 相对图片随导出一起复制，并把引用改写到 ./images/
            File imgDir = new File(dir, "images");
            String body = MarkdownHtmlExporter.renderBody(markdown);
            body = exportImages(body, sourceDir, imgDir);

            StringBuilder html = new StringBuilder();
            html.append("<!DOCTYPE html>\n");
            html.append("<html>\n<head>\n<meta charset=\"utf-8\" />\n");
            html.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\" />\n");
            html.append("<title>").append(htmlFile.getName()).append("</title>\n");
            html.append("<style>\n").append(MarkdownHtmlExporter.documentCss()).append("\n</style>\n");
            html.append("</head>\n<body>\n<article class=\"markdown-body\">\n");
            html.append(body);
            html.append("\n</article>\n</body>\n</html>");
            try (FileWriter writer = new FileWriter(htmlFile)) {
                writer.write(html.toString());
                writer.flush();
            } catch (IOException e) {
                e.printStackTrace();
                Platform.runLater(() -> showError("HTML 导出失败: " + e.getMessage()));
            }
        }).whenComplete((aVoid, error) -> Platform.runLater(() -> rootPane.setCursor(Cursor.DEFAULT)));
    }

    /** 把 Markdown 图片复制到导出目录，并重写 HTML 中的相对路径。 */
    private String exportImages(String body, Path sourceDir, File imgDir) {
        if (sourceDir == null || body.isEmpty()) {
            return body;
        }
        Matcher matcher = IMG_SRC.matcher(body);
        StringBuilder result = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            result.append(body, last, matcher.start());
            last = matcher.end();
            String src = matcher.group(2);
            result.append(matcher.group(1)).append('"')
                    .append(rewriteImageSrc(src, sourceDir, imgDir)).append('"');
        }
        result.append(body.substring(last));
        return result.toString();
    }

    private static final Pattern IMG_SRC = Pattern.compile(
            "(<img[^>]*?src=)\"([^\"]*)\"", Pattern.CASE_INSENSITIVE);

    private String rewriteImageSrc(String src, Path sourceDir, File imgDir) {
        if (src.startsWith("http://") || src.startsWith("https://")
                || src.startsWith("data:") || src.startsWith("/")) {
            return src;
        }
        Path imagePath = sourceDir.resolve(src).normalize();
        if (!Files.isReadable(imagePath)) {
            return src;
        }
        try {
            if (!imgDir.isDirectory() && !imgDir.mkdirs()) {
                return src;
            }
            Path target = imgDir.toPath().resolve(imagePath.getFileName().toString());
            if (!Files.exists(target)) {
                Files.copy(imagePath, target);
            }
            return "./images/" + target.getFileName();
        } catch (IOException e) {
            e.printStackTrace();
            return src;
        }
    }

    private void showError(String content){
        Alert error = new Alert(Alert.AlertType.ERROR);
        error.setContentText(content);
        error.show();
    }
}
