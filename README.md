# MarkBook

一款用 JavaFX 编写的开源 Markdown 编辑器：**所见即所得**，全部由 JavaFX 原生控件渲染，不依赖 WebView。

这也是一个用于学习如何实现所见即所得编辑器的探索项目，代码以学习和分享为目的。

![MarkBook 界面](snapshot.png)

## 特性

- **所见即所得**：标题、列表、引用、代码块、表格、图片、数学公式就地排版，点击块即可编辑，标记符号编辑时才显示
- **无需 WebView**：不使用内嵌浏览器，启动轻、无 JS 依赖，内存中始终保存原始 Markdown，保存与导出不丢信息
- **行内样式**：加粗、斜体、粗斜体、删除线、行内代码、链接、自动链接
- **数学公式**：行内 `$...$` 与行间 `$$...$$`，由 jlatexmath 在本地渲染，支持矩阵、求和、分式等 LaTeX 语法
- **三种视图**：所见即所得 / 带语法高亮的源码 / 只读阅读模式
- **查找与替换**：`Ctrl+F` 查找，带命中高亮与替换全部
- **文件树与大纲**：左侧侧边栏可切换目录 / 大纲；拖动分隔条后调整窗口大小仍按比例保持
- **导出 HTML**：导出为自包含的 HTML 文件，公式内嵌为图片、相对图片随导出复制
- **外观设置**：可设置编辑器字体与字号
- **跨平台**：支持 Windows、Linux、macOS

完整的功能演示见 [demo.md](demo.md)：在 MarkBook 中打开它，即可查看所有块类型、行内样式与数学公式的实际效果。

## 实现说明

预览不再使用 `WebView`：`MarkdownBlock` 把文档切成"源码行区间"，
`BlockRenderer` 只读取源码并渲染成 JavaFX 节点，块被点击时才替换成
RichTextFX 编辑控件（显示淡化标记）。块的渲染永不改写文本，
因此内存中的文档始终是原始 Markdown。
源码模式使用 OpenJFX 孵化模块 `jfx-incubator-richtext` 的 `CodeArea`，
语法高亮通过 `SyntaxDecorator` 按段落生成。

相关代码在 `src/main/java/com/ggx/markbook/editor/wysiwyg/`。

## 构建与运行

需要 JDK 27（JavaFX 27 由 Gradle 的 JavaFX 插件自动解析下载），Gradle 使用自带的 `./gradlew`（9.9.4）。

```bash
./gradlew build      # 编译并运行测试
./gradlew run        # 启动应用
```

## 依赖版本

* JavaFX 27.0.1.1
* OpenJFX jfx-incubator-richtext 27.0.1.1（源码模式 CodeArea）
* RichTextFX 0.11.7
* flexmark-java 0.64.8
* jlatexmath 1.0.7
* JUnit 6.1.3

## TODO

* 时序图，流程图支持
* 自定义 CSS 属性
* 更多的设置选项

## Thanks very much

* [RichTextFX](https://github.com/FXMisc/RichTextFX)
* [ReactFX](https://github.com/TomasMikula/ReactFX)
* [flexmark-java](https://github.com/vsch/flexmark-java)
* [jlatexmath](https://github.com/opencollab/jlatexmath)
* [Markdown Writer FX](https://github.com/JFormDesigner/markdown-writer-fx)

### 特别感谢

十分感谢 [Markdown Writer FX](https://github.com/JFormDesigner/markdown-writer-fx) 项目，给了我不少参考和建议。

## Contact

如有遇到问题可以在 issues 中提问。<br>
我的 QQ 群：392154157<br>
推荐国内的 JavaFX 交流群：518914410。欢迎您的加入
