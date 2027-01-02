package ru.wancheez.b216widgets;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.TextView;
import ru.wancheez.b216widgets.WidgetSpec.Block;

/** Layout at the launcher's nominal dimensions first, then scale the whole preview. */
final class WidgetPreview extends FrameLayout {
    interface Actions {
        void select(int pos);
        boolean canMove(Block from, int pos);
        int dropPosition(Block from, int touched);
        void move(Block from, int pos);
    }

    private final GridLayout grid;
    private final int width, height;

    WidgetPreview(Context context) {
        super(context);
        width = dp(682);
        height = dp(330);
        grid = new GridLayout(context);
        grid.setPivotX(0);
        grid.setPivotY(0);
        addView(grid, new LayoutParams(width, height));
    }

    private int dp(int size) { return CardFrame.dp(getContext(), size); }

    @Override protected void onMeasure(int w, int h) {
        int scaled = resolveSize(width, w);
        setMeasuredDimension(scaled, resolveSize(Math.round(scaled * (float)height / width), h));
        grid.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        grid.setScaleX(scaled / (float)width);
        grid.setScaleY(scaled / (float)width);
    }

    void show(WidgetSpec card, ClimateTheme mode, int selected, Block moving, Actions actions) {
        grid.removeAllViews();
        grid.setBackground(CardFrame.background(getContext(),
                mode == ClimateTheme.DAY ? 0xfffcfdfd : 0xff243145, mode.border));
        WidgetGrid.setup(grid);
        boolean edit = actions != null;
        int accent = mode == ClimateTheme.DAY ? 0xff007965 : 0xff72e5c4;
        for (int p = 0; p < 8; p++) {
            int pos = p;
            Block block = card.at(pos);
            if (block == moving) block = null;
            if ((!edit && block == null) || (block != null && block.pos != pos)) continue;
            final Block current = block;
            View tile;
            if (block == null) {
                TextView add = new TextView(getContext());
                add.setText("＋");
                add.setTextSize(34);
                add.setGravity(Gravity.CENTER);
                add.setTextColor(mode.status);
                add.setContentDescription("Добавить блок " + (pos+1));
                tile = add;
            } else {
                WidgetCell cell = new WidgetCell(getContext(), block, true);
                cell.colors(mode);
                if (!edit) cell.divideFrom(card);
                tile = cell;
            }
            grid.addView(tile, WidgetGrid.slot(pos, block == null ? 1 : block.width, block == null ? 1 : block.height));
            if (!edit) continue;
            tile.setOnClickListener(v -> actions.select(pos));
            boolean target = moving != null && actions.canMove(moving, pos);
            GradientDrawable edge = CardFrame.background(getContext(), Color.TRANSPARENT, mode.outline);
            if (moving != null && !target) tile.setAlpha(.42f);
            if (target || selected == pos) edge.setStroke(dp(3), accent);
            tile.setForeground(edge);
            if (block != null && moving == null)
                tile.setOnLongClickListener(v -> v.startDragAndDrop(null, new DragShadowBuilder(v), current, 0));
        }

        if (!edit) {
            grid.setOnDragListener(null);
            return;
        }
        GradientDrawable hover = CardFrame.background(getContext(), 0x336acdbb, accent);
        hover.setStroke(dp(3), accent);
        grid.setOnDragListener((v, event) -> {
            if (!(event.getLocalState() instanceof Block)) return false;
            Block from = (Block) event.getLocalState();
            if (!card.blocks.contains(from)) return false;
            int action = event.getAction();
            if (action == DragEvent.ACTION_DRAG_ENDED || action == DragEvent.ACTION_DRAG_EXITED)
                grid.getOverlay().remove(hover);
            if (action == DragEvent.ACTION_DROP || action == DragEvent.ACTION_DRAG_LOCATION) {
                int pad = grid.getPaddingLeft();
                float cw = (width - 2*pad) / 4f, ch = (height - 2*pad) / 2f;
                float x = (event.getX() - pad) / cw, y = (event.getY() - pad) / ch;
                int pos = x < 0 || y < 0 || x >= 4 || y >= 2 ? -1
                        : actions.dropPosition(from, (int)y*4 + (int)x);
                if (pos < 0 || action == DragEvent.ACTION_DROP) grid.getOverlay().remove(hover);
                if (pos < 0) return false;
                if (action == DragEvent.ACTION_DROP) grid.post(() -> actions.move(from, pos));
                else {
                    int left = pad + Math.round(pos%4 * cw), top = pad + Math.round(pos/4 * ch);
                    hover.setBounds(left, top, left + Math.round(from.width*cw), top + Math.round(from.height*ch));
                    grid.getOverlay().add(hover);
                }
            }
            return true;
        });
    }
}
