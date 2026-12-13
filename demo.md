# MarkBook 所见即所得演示

这一份文件用来检验新的块级渲染：**不用 WebView**，全部由 JavaFX 原生控件绘制。
点击任意块即可就地编辑，光标离开后折回排版视图。

## 行内样式

普通文字里可以混排 **加粗**、*斜体*、***粗斜体***、~~删除线~~、`行内代码`、
[外部链接](https://example.com) 以及自动链接 <https://openjfx.io>。

需要字面量时用转义：\*这不是斜体\*，反引号也可以 `` `a*b` `` 这样用。
行内代码里不会被当成强调：`int count = a * b;`。

## 列表

- 无序列表第一项
- 第二项带有 `code` 片段
  - 嵌套的第二层
  - 还有一个
- 第三项

1. 有序列表第一步
2. 第二步
3. 第三步

- [x] 已完成的任务项
- [ ] 未完成的任务项
- [x] 渲染器已经支持复选框

## 引用

> 单行引用：文字的节奏应该慢下来。
>
> 引用里也可以有 **加粗** 和 `代码`。

## 代码块

```java
public final class BlockRenderer {
    // 围栏代码块保留原始缩进
    private Node render(MarkdownDocument document, MarkdownBlock block) {
        return switch (block.type()) {
            case HEADING -> headingBlock(document, block);
            case TABLE -> tableBlock(document, block);
            default -> paragraphBlock(document, block);
        };
    }
}
```

```python
def visible_text(source: str) -> str:
    return "".join(span.text(source) for span in parse(source) if not span.marker)
```

## 表格

| 能力 | WebView 方案 | 原生渲染 |
|:-----|:------------:|---------:|
| 启动开销 | 重 | 轻 |
| 图片渲染 | 支持 | 支持 |
| 代码高亮 | Prism.js | 语法着色保留 |
| 保存无损 | 是 | 是 |

## 图片

![MarkBook 图标](src/main/resources/icons/md_24.png)

## 分割线
---

## Setext 标题
二级标题可以用下划线写法

## 原始 HTML

<div align="center">这一块按原文显示，不会被解析</div>

## 结尾

到这里所有块类型都走了一遍：标题、段落、列表、任务列表、引用、围栏代码、
表格、图片、分割线、Setext 标题和原始 HTML。

## aaa



# test

## dadsa


## 数学公式

行内公式：质能方程 $E=mc^2$，勾股定理 $a^2+b^2=c^2$，还有 $\alpha+\beta=\gamma$。
跨公式的强调也成立：**加粗 $x_1$ 与 $y_2$ 都在这一段里**。

行间公式（显示式）：

$$
\int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}
$$

矩阵与求和：

$$
\begin{pmatrix} a & b \\ c & d \end{pmatrix}
\qquad
\sum_{i=1}^{n} i = \frac{n(n+1)}{2}
$$

单行写法的行间公式：$$f(x)=\frac{1}{1+e^{-x}}$$

几个边界情况：金额不该被当成公式（$5 和 $10），公式写错会退回原文显示（$\unknowncommand{x}$）。
