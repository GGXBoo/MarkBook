# FxMarkdownEditor #

**时隔多年，一直奔波在温饱线上，该项目也就搁置了，最近有想法重新捡起来，继续完善此项目，等空下来将会有一场大的变革**

使用JavaFx编写的开源Markdown编辑器，代码用于学习和分享使用。

![fxMarkdownEditor snapshot](snapshot.png)
### Features ###

* 块级所见即所得编辑（不依赖 WebView，全部用 JavaFX 原生控件渲染）
* 标题/列表/引用/代码块/表格/图片就地排版，标记符号点击时才显示
* 单栏写作视图 + 带语法高亮的源码视图 + 只读预览三种模式
* 查找和替换
* 文件树结构目录层次
* 文章标题大纲
* 导出为自包含 HTML（无 JS 依赖）
* 支持Windows,Linux,MacOs

### 实现说明 ###

预览不再使用 `WebView`：`MarkdownBlock` 把文档切成"源码行区间"，
`BlockRenderer` 只读取源码渲染成 JavaFX 节点，块被点击时才替换成
RichTextFX 编辑控件（显示淡化标记）。块的渲染永不改写文本，
因此内存中的文档始终是原始 Markdown，保存与导出都不会丢信息。

相关代码在 `src/main/java/com/ggx/editor/editor/wysiwyg/`。

### TODO ###

* 数学公式支持
* 时序图，流程图支持
* 自定义CSS属性
* 更多的设置选项

### Requirements ###
JDK 25（含 JavaFX 25，由 Gradle 的 JavaFX 插件自动解析下载）。
Gradle 9.9.4（使用自带的 `./gradlew`）。

构建与运行：

```
./gradlew build      # 编译
./gradlew run        # 启动应用
```

### 依赖版本 ###

* JavaFX 25.0.5.1
* RichTextFX 0.11.7
* flexmark-java 0.64.8
* JUnit 6.1.3

### Thanks very much ###

* [RichTextFX](https://github.com/FXMisc/RichTextFX)
* [ReactFX](https://github.com/TomasMikula/ReactFX)
* [flexmark-java](https://github.com/vsch/flexmark-java)
* [Markdown Writer FX](https://github.com/JFormDesigner/markdown-writer-fx)

#### 特别感谢 ####
十分感谢[Markdown Writer FX](https://github.com/JFormDesigner/markdown-writer-fx)项目，给了我不少参考和建议。
尤其是对于我这种JavaFx刚接触的门外汉来说。

### Contact ###

如有遇到问题可以在issues中提问。<br>
我的QQ群：392154157<br>
推荐国内的JavaFx交流群：518914410。欢迎您的加入

