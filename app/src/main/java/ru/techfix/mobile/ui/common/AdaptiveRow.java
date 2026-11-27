package ru.techfix.mobile.ui.common;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;

import ru.techfix.mobile.R;

/** Размещает поля рядом, пока их содержимое помещается в одну строку. */
public final class AdaptiveRow extends LinearLayout {

    /** Добавляет интервал между полями в обоих направлениях. */
    public AdaptiveRow(Context context, AttributeSet attrs) {
        super(context, attrs);
        setDividerDrawable(context.getDrawable(R.drawable.field_spacing));
        setShowDividers(SHOW_DIVIDER_MIDDLE);
        setBaselineAligned(false);
    }

    /** Измеряет естественную ширину полей с текущим шрифтом перед выбором ориентации. */
    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int needed = getPaddingLeft() + getPaddingRight();
        int visible = 0;
        int unconstrained = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (int i = 0; i < getChildCount(); i++) {
            View field = getChildAt(i);
            if (field.getVisibility() == GONE) continue;
            field.measure(unconstrained, unconstrained);
            LayoutParams params = (LayoutParams) field.getLayoutParams();
            needed += field.getMeasuredWidth() + params.leftMargin + params.rightMargin;
            visible++;
        }
        needed += Math.max(0, visible - 1) * getDividerDrawable().getIntrinsicWidth();
        boolean stack = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                && needed > MeasureSpec.getSize(widthSpec);
        setOrientation(stack ? VERTICAL : HORIZONTAL);
        super.onMeasure(widthSpec, heightSpec);
    }
}
