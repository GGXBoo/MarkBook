package com.ggx.markbook.widget;

import javafx.scene.control.SplitPane;

/**
 * 支持固定分割比例的 {@link SplitPane}。
 *
 * <p>JavaFX 的 SplitPane 在父容器尺寸变化（例如窗口最大化）时，会把新增宽度
 * 平均分给左右两栏，而不是按比例缩放。实测：启动时设 {@code 0.18}，窗口从
 * 900 宽最大化到 1920 后，分隔条漂到 {@code 0.35}，左栏从 161px 变成 671px，
 * 比例完全失真。</p>
 *
 * <p>这里在每次宽度变化引起的布局之后重新应用目标比例。只在宽度变化时纠正，
 * 因此用户手动拖动分隔条仍会被保留（拖动不改变容器宽度）。</p>
 */
public class RatioSplitPane extends SplitPane {

    /** 目标分割比例（0~1）；小于 0 表示未设置，不做纠正。 */
    private double ratio = -1;

    /** 防止在纠正布局时递归触发。 */
    private boolean applying;

    /** 上一次布局时的容器宽度，用于区分“窗口缩放”与“用户拖动”。 */
    private double lastWidth = -1;

    /** 设置目标比例并立即应用。 */
    public void setRatio(double ratio) {
        this.ratio = ratio;
        applyRatio();
    }

    public double getRatio() {
        return ratio;
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        if (applying || ratio < 0 || getItems().size() < 2) {
            return;
        }
        double width = getWidth();
        if (width <= 0) {
            return;
        }
        // 只在容器宽度变化时纠正（窗口缩放/最大化），
        // 用户拖动分隔条不会改变宽度，因此不会被强行拉回。
        if (width != lastWidth) {
            lastWidth = width;
            applyRatio();
            // 比例变了要重排一次，让子节点按新位置布局
            super.layoutChildren();
            return;
        }
        // 宽度没变：这次布局只可能是用户拖动了分隔条。
        // 把拖动后的位置记为新的目标比例，后续缩放窗口才会跟着走，
        // 否则一缩放就跳回 0.18。
        double[] positions = getDividerPositions();
        if (positions.length > 0
                && positions[0] > 0 && positions[0] < 1
                && Math.abs(positions[0] - ratio) > 0.002) {
            ratio = positions[0];
        }
    }

    private void applyRatio() {
        if (getItems().size() < 2) {
            return;
        }
        applying = true;
        try {
            setDividerPositions(ratio);
        } finally {
            applying = false;
        }
    }
}
