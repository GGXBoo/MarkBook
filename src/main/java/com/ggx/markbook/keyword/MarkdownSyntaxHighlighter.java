package com.ggx.markbook.keyword;

import com.ggx.markbook.utils.Range;
import com.vladsch.flexmark.ast.*;
import com.vladsch.flexmark.ext.abbreviation.Abbreviation;
import com.vladsch.flexmark.ext.abbreviation.AbbreviationBlock;
import com.vladsch.flexmark.ext.aside.AsideBlock;
import com.vladsch.flexmark.ext.gfm.strikethrough.Strikethrough;
import com.vladsch.flexmark.ext.tables.*;
import com.vladsch.flexmark.ext.gfm.tasklist.TaskListItem;
import com.vladsch.flexmark.ext.wikilink.WikiLink;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.sequence.BasedSequence;

import java.util.*;

/**
 * Markdown 语法高亮.
 *
 * 使用 flexmark-java AST 计算样式区间，不直接依赖任何编辑控件。
 * 结果由 {@link MarkdownSourceDecorator} 转换成 RichParagraph。
 */
public class MarkdownSyntaxHighlighter
{
	/*private*/ enum StyleClass {
		// headers
		h1,
		h2,
		h3,
		h4,
		h5,
		h6,

		// inlines
		strong,
		em,
		del,
		a,
		img,
		code,
		br,

		// blocks
		pre,
		blockquote,
		aside,

		// lists
		ul,
		ol,
		li,
		liopen,
		liopentask,
		dl,
		dt,
		dd,

		// tables
		table,
		thead,
		tbody,
		tr,
		th,
		td,

		// misc
		html,
		reference,
		abbrdef,
		abbr,

		_c1, _c2, _c3, _c4, _c5, _c6, _c7, _c8, _c9, _c10,
		_c11, _c12, _c13, _c14, _c15, _c16, _c17, _c18, _c19, _c20;

		private static final HashMap<String, StyleClass> customMap = new HashMap<>();
		private static int nextCustom = 1;
		private String cssClass;
		private String cssClass2;

		static synchronized StyleClass custom(String cssClass) {
			return custom(cssClass, null);
		}

		static synchronized StyleClass custom(String cssClass, String cssClass2) {
			StyleClass styleClass = customMap.get(cssClass);
			if (styleClass != null)
				return styleClass;

			styleClass = StyleClass.valueOf("_c" + nextCustom++);
			styleClass.cssClass = cssClass;
			styleClass.cssClass2 = cssClass2;
			customMap.put(cssClass, styleClass);
			return styleClass;
		}

		String cssClass() {
			return (cssClass != null) ? cssClass : name();
		}
	};

	private static final java.util.concurrent.ConcurrentHashMap<Long, Collection<String>> styleClassesCache =
			new java.util.concurrent.ConcurrentHashMap<>();
	private static final HashMap<Class<? extends Node>, StyleClass> node2style = new HashMap<>();
	private static final HashMap<Class<? extends Node>, StyleClass> node2lineStyle = new HashMap<>();

	static {
		// inlines
		node2style.put(StrongEmphasis.class, StyleClass.strong);
		node2style.put(Emphasis.class, StyleClass.em);
		node2style.put(Strikethrough.class, StyleClass.del);
		node2style.put(Link.class, StyleClass.a);
		node2style.put(LinkRef.class, StyleClass.a);
		node2style.put(AutoLink.class, StyleClass.a);
		node2style.put(MailLink.class, StyleClass.a);
		node2style.put(WikiLink.class, StyleClass.a);
		node2style.put(Image.class, StyleClass.img);
		node2style.put(ImageRef.class, StyleClass.img);
		node2style.put(Code.class, StyleClass.code);
		node2style.put(HardLineBreak.class, StyleClass.br);

		// blocks
		node2lineStyle.put(FencedCodeBlock.class, StyleClass.pre);
		node2lineStyle.put(IndentedCodeBlock.class, StyleClass.pre);
		node2style.put(IndentedCodeBlock.class, StyleClass.pre);
		node2style.put(BlockQuote.class, StyleClass.blockquote);
		node2style.put(AsideBlock.class, StyleClass.aside);

		// lists
		node2style.put(BulletList.class, StyleClass.ul);
		node2style.put(OrderedList.class, StyleClass.ol);
		node2style.put(BulletListItem.class, StyleClass.li);
		node2style.put(OrderedListItem.class, StyleClass.li);
		node2style.put(TaskListItem.class, StyleClass.li);

		// tables
		node2lineStyle.put(TableBlock.class, StyleClass.table);
		node2style.put(TableHead.class, StyleClass.thead);
		node2style.put(TableBody.class, StyleClass.tbody);
		node2style.put(TableRow.class, StyleClass.tr);

		// misc
		node2style.put(Reference.class, StyleClass.reference);
		node2style.put(AbbreviationBlock.class, StyleClass.abbrdef);
		node2style.put(Abbreviation.class, StyleClass.abbr);
	}

	private final String text;
	private final int[] lineStarts;
	private ArrayList<StyleRange> styleRanges;
	private ArrayList<StyleRange> lineStyleRanges;

	/**
	 * 计算整篇文档的样式区间。偏移量都是原始文本中的字符偏移（包含换行符）；
	 * 行样式区间的起止是行号（从 0 开始，不含结束行）。
	 */
	public static Result compute(String text, Node astRoot, List<ExtraStyledRanges> extraStyledRanges) {
		return new MarkdownSyntaxHighlighter(text == null ? "" : text)
				.highlight(astRoot, extraStyledRanges);
	}

	private MarkdownSyntaxHighlighter(String text) {
		this.text = text;
		this.lineStarts = computeLineStarts(text);
	}

	private static int[] computeLineStarts(String text) {
		int lineCount = 1;
		for (int i = 0; i < text.length(); i++) {
			if (text.charAt(i) == '\n') {
				lineCount++;
			}
		}
		int[] starts = new int[lineCount];
		int line = 1;
		for (int i = 0; i < text.length(); i++) {
			if (text.charAt(i) == '\n') {
				starts[line++] = i + 1;
			}
		}
		return starts;
	}

	private Result highlight(Node astRoot, List<ExtraStyledRanges> extraStyledRanges) {
		styleRanges = new ArrayList<>();
		lineStyleRanges = new ArrayList<>();
		if (astRoot != null) {
			traverse(astRoot);
		}

		if (extraStyledRanges != null) {
			long extraStyleBits = 1L << StyleClass.values().length;
			for (ExtraStyledRanges extraStyledRange : extraStyledRanges) {
				for (Range extraRange : extraStyledRange.ranges) {
					if (extraRange != null) {
						addStyledRange(styleRanges, extraRange.start, extraRange.end, extraStyleBits);
					}
				}
				extraStyleBits <<= 1;
			}
			// 额外样式的位值会改变缓存键，避免沿用旧结果
			styleClassesCache.clear();
		}

		return new Result(text, lineStarts, styleRanges, lineStyleRanges, extraStyledRanges);
	}

	/**
	 * 深度优先遍历 AST 并应用样式。
	 *
	 * flexmark 0.64+ 的 NodeVisitor.visit 是 final 方法，旧版通过匿名子类
	 * 覆写 visit() 的做法无法编译；这里用等价递归实现，遍历顺序与
	 * 样式应用规则保持不变。
	 */
	private void traverse(Node node) {
		Class<? extends Node> nodeClass = node.getClass();

		StyleClass style = node2style.get(nodeClass);
		if (style != null)
			setStyleClass(node, style);

		StyleClass lineStyle = node2lineStyle.get(nodeClass);
		if (lineStyle != null)
			setLineStyleClass(node, lineStyle);

		if (node instanceof TaskListItem)
			visit((TaskListItem) node);
		else if (node instanceof ListItem)
			visit((ListItem) node);
		else if (node instanceof Heading)
			visit((Heading) node);
		else if (node instanceof TableCell)
			visit((TableCell) node);
		else if (node instanceof FencedCodeBlock)
			visit((FencedCodeBlock) node);
		else if (node instanceof HtmlBlockBase)
			visit((HtmlBlockBase) node);
		else if (node instanceof HtmlInlineBase)
			visit((HtmlInlineBase) node);
		else if (node instanceof HtmlEntity)
			visit((HtmlEntity) node);

		for (Node child = node.getFirstChild(); child != null; child = child.getNext())
			traverse(child);
	}

	static Collection<String> toStyleClasses(long bits, List<ExtraStyledRanges> extraStyledRanges) {
		if (bits == 0)
			return Collections.emptyList();

		Collection<String> styleClasses = styleClassesCache.get(bits);
		if (styleClasses != null)
			return styleClasses;

		styleClasses = new ArrayList<>(1);
		for (StyleClass styleClass : StyleClass.values()) {
			if ((bits & (1L << styleClass.ordinal())) != 0) {
				styleClasses.add(styleClass.cssClass());
				if (styleClass.cssClass2 != null)
					styleClasses.add(styleClass.cssClass2);
			}
		}

		if (extraStyledRanges != null) {
			long extraStyleBits = 1L << StyleClass.values().length;
			for (ExtraStyledRanges extraStyledRange : extraStyledRanges) {
				if ((bits & extraStyleBits) != 0)
					styleClasses.add(extraStyledRange.styleClass);
				extraStyleBits <<= 1;
			}
		}
		styleClassesCache.put(bits, styleClasses);
		return styleClasses;
	}

	private void visit(Heading node) {
		StyleClass styleClass;
		switch (node.getLevel()) {
			case 1: styleClass = StyleClass.h1; break;
			case 2: styleClass = StyleClass.h2; break;
			case 3: styleClass = StyleClass.h3; break;
			case 4: styleClass = StyleClass.h4; break;
			case 5: styleClass = StyleClass.h5; break;
			case 6: styleClass = StyleClass.h6; break;
			default: return;
		}
		setStyleClass(node, styleClass);
	}

	private void visit(ListItem node) {
		setStyleClass(node.getOpeningMarker(), StyleClass.liopen);
	}

	private void visit(TaskListItem node) {
		setStyleClass(node.getOpeningMarker(), StyleClass.liopen);
		setStyleClass(node.getMarkerSuffix(), StyleClass.liopentask);
	}

	private void visit(TableCell node) {
		setStyleClass(node, node.isHeader() ?  StyleClass.th : StyleClass.td);
	}

	private void visit(FencedCodeBlock node) {
		String language = node.getInfo().toString();
		if (highlightSequence(node.getContentChars(), language)) {
			setStyleClass(node.getOpeningFence(), StyleClass.pre);
			setStyleClass(node.getInfo(), StyleClass.pre);
			setStyleClass(node.getClosingFence(), StyleClass.pre);
		} else
			setStyleClass(node, StyleClass.pre);
	}

	private void visit(HtmlBlockBase node) {
		setLineStyleClass(node, StyleClass.html);
		highlightSequence(node.getChars(), "html");
	}

	private void visit(HtmlInlineBase node) {
		setStyleClass(node, StyleClass.html);
		highlightSequence(node.getChars(), "html");
	}

	private void visit(HtmlEntity node) {
		setStyleClass(node, StyleClass.html);
		setStyleClass(node, StyleClass.custom("entity", "token"));
	}

	private boolean highlightSequence(BasedSequence sequence, String language) {
		SyntaxHighlighter.HighlightConsumer highlighter = new SyntaxHighlighter.HighlightConsumer() {
			private int index = sequence.getStartOffset();

			@Override
			public void accept(int length, String style) {
				if (style != null)
					addStyledRange(styleRanges, index, index + length, StyleClass.custom(style, "token"));
				index += length;
			}
		};
		return SyntaxHighlighter.highlight(sequence.toString(), language, highlighter);
	}

	private void setStyleClass(Node node, StyleClass styleClass) {
		setStyleClass(node.getChars(), styleClass);
	}

	private void setStyleClass(BasedSequence sequence, StyleClass styleClass) {
		int start = sequence.getStartOffset();
		int end = sequence.getEndOffset();

		addStyledRange(styleRanges, start, end, styleClass);
	}

	/** 偏移量所在的行号（从 0 开始）。 */
	private int lineAtOffset(int offset) {
		int clamped = Math.max(0, Math.min(offset, text.length()));
		int low = 0;
		int high = lineStarts.length - 1;
		while (low < high) {
			int mid = (low + high + 1) >>> 1;
			if (lineStarts[mid] <= clamped) {
				low = mid;
			} else {
				high = mid - 1;
			}
		}
		return low;
	}

	private void setLineStyleClass(Node node, StyleClass styleClass) {
		int start = lineAtOffset(node.getStartOffset());
		int lastOffset = node.getEndOffset() - 1;
		if (lastOffset < node.getStartOffset()) {
			lastOffset = node.getStartOffset();
		}
		int end = Math.min(lineStarts.length, lineAtOffset(lastOffset) + 1);

		addStyledRange(lineStyleRanges, start, end, styleClass);
	}

	static void addStyledRange(ArrayList<StyleRange> styleRanges, int begin, int end, StyleClass styleClass) {
		long styleBits = 1L << styleClass.ordinal();
		addStyledRange(styleRanges, begin, end, styleBits);
	}

	private static void addStyledRange(ArrayList<StyleRange> styleRanges, int begin, int end, long styleBits) {
		final int lastIndex = styleRanges.size() - 1;

		// 检查列表是否为空
		if (styleRanges.isEmpty()) {
			styleRanges.add(new StyleRange(begin, end, styleBits));
			return;
		}

		// 检查新范围是否在最后一个范围之后
		final StyleRange lastRange = styleRanges.get(lastIndex);
		if (begin >= lastRange.end) {
			styleRanges.add(new StyleRange(begin, end, styleBits));
			return;
		}

		// 从上到下遍历现有的范围
		for (int i = lastIndex; i >= 0; i--) {
			StyleRange range = styleRanges.get(i);
			if (end <= range.begin) {
				//新的范围在现有的范围之前（没有重叠）就什么也不做
				continue;
			}

			if (begin >= range.end) {
				// 现有范围在新范围之前（无重叠）
				if (begin < styleRanges.get(i+1).begin) {
					//新范围在这个范围之后开始（可能与下一个范围重叠）作添加
					int end2 = Math.min(end, styleRanges.get(i+1).begin);
					styleRanges.add(i + 1, new StyleRange(begin, end2, styleBits));
				}

				break;
			}

			if (end > range.end) {
				//新范围在这个范围之后结束（可能与下一个范围重叠）-> 添加
				int end2 = (i == lastIndex) ? end : Math.min(end, styleRanges.get(i+1).begin);
				if (end2 > range.end)
					styleRanges.add(i + 1, new StyleRange(range.end, end2, styleBits));
			}

			if (begin < range.end && end > range.begin) {
				// the new range overlaps the existing range somewhere

				if (begin <= range.begin && end >= range.end) {
					// new range completely overlaps existing range --> merge style bits
					styleRanges.set(i, new StyleRange(range.begin, range.end, range.styleBits | styleBits));
				} else if (begin <= range.begin && end < range.end) {
					// new range overlaps at the begin with existing range --> split range
					styleRanges.set(i, new StyleRange(range.begin, end, range.styleBits | styleBits));
					styleRanges.add(i + 1, new StyleRange(end, range.end, range.styleBits));
				} else if (begin > range.begin && end >= range.end) {
					// new range overlaps at the end with existing range --> split range
					styleRanges.set(i, new StyleRange(range.begin, begin, range.styleBits));
					styleRanges.add(i + 1, new StyleRange(begin, range.end, range.styleBits | styleBits));
				} else if (begin > range.begin && end < range.end) {
					// new range is in existing range --> split range
					styleRanges.set(i, new StyleRange(range.begin, begin, range.styleBits));
					styleRanges.add(i + 1, new StyleRange(begin, end, range.styleBits | styleBits));
					styleRanges.add(i + 2, new StyleRange(end, range.end, range.styleBits));
				}
			}
		}

		// check whether new range starts before first range
		if (begin < styleRanges.get(0).begin) {
			// add new range (part) before first range
			int end2 = Math.min(end, styleRanges.get(0).begin);
			styleRanges.add(0, new StyleRange(begin, end2, styleBits));
		}
	}

	public static final class Result {
		final String text;
		final int[] lineStarts;
		final List<StyleRange> styleRanges;
		final List<StyleRange> lineStyleRanges;
		final List<ExtraStyledRanges> extraStyledRanges;

		Result(String text, int[] lineStarts, List<StyleRange> styleRanges,
			   List<StyleRange> lineStyleRanges, List<ExtraStyledRanges> extraStyledRanges) {
			this.text = text;
			this.lineStarts = lineStarts;
			this.styleRanges = styleRanges;
			this.lineStyleRanges = lineStyleRanges;
			this.extraStyledRanges = extraStyledRanges;
		}

		public int lineCount() {
			return lineStarts.length;
		}

		public int lineStart(int line) {
			return lineStarts[Math.max(0, Math.min(line, lineStarts.length - 1))];
		}

		public int lineLength(int line) {
			int index = Math.max(0, Math.min(line, lineStarts.length - 1));
			int start = lineStarts[index];
			int end = (index + 1 < lineStarts.length) ? lineStarts[index + 1] - 1 : text.length();
			return Math.max(0, end - start);
		}

		public List<StyleRange> styleRanges() {
			return styleRanges;
		}

		public List<StyleRange> lineStyleRanges() {
			return lineStyleRanges;
		}

		public Collection<String> classesFor(long styleBits) {
			return toStyleClasses(styleBits, extraStyledRanges);
		}
	}

	public static class StyleRange
	{
		final int begin;		// 包含
		final int end;			// 不包含
		final long styleBits;	// 1 << StyleClass.ordinal()

		StyleRange(int begin, int end, long styleBits) {
			this.begin = begin;
			this.end = end;
			this.styleBits = styleBits;
		}

		public int begin() {
			return begin;
		}

		public int end() {
			return end;
		}

		public long styleBits() {
			return styleBits;
		}
	}

	public static class ExtraStyledRanges {
		final String styleClass;
		final List<Range> ranges;

		public ExtraStyledRanges(String styleClass, List<Range> ranges) {
			this.styleClass = styleClass;
			this.ranges = ranges;
		}
	}
}
