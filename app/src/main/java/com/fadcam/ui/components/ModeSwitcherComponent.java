package com.fadcam.ui.components;

import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.TextView;

import com.fadcam.Constants;
import com.fadcam.MainActivity;
import com.fadcam.R;

import java.util.function.Consumer;

public final class ModeSwitcherComponent {
    private final View camera, screen, indicator;
    private final Consumer<String> select;
    private final int slop;
    private String current;
    private float downX, origin;
    private boolean dragging;

    public ModeSwitcherComponent(View root, Consumer<String> select) {
        this.select = select;
        slop = ViewConfiguration.get(root.getContext()).getScaledTouchSlop();
        camera = root.findViewById(R.id.segment_fadcam);
        screen = root.findViewById(R.id.segment_fadrec);
        indicator = root.findViewById(R.id.segment_active_indicator);
        for (View item : new View[]{camera, screen}) {
            item.setOnClickListener(v -> choose(v == screen));
            item.setOnTouchListener(this::touch);
            item.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> align(false));
        }
    }

    public String getCurrentMode() {
        return current;
    }

    public void setActiveMode(String mode) {
        current = mode;
        resetDrag();
        boolean rec = Constants.MODE_FADREC.equals(mode);
        style(camera, R.id.text_fadcam, !rec);
        style(screen, R.id.text_fadrec, rec);
        align(false);
    }

    private void style(View item, int id, boolean selected) {
        item.setSelected(selected);
        TextView label = item.findViewById(id);
        label.setTextColor(item.getContext().getColor(selected ? R.color.light_selected_text : R.color.light_text));
        label.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
    }

    private float left(View item) {
        return ((View) item.getParent()).getLeft() + item.getLeft();
    }

    private void align(boolean animate) {
        View target = Constants.MODE_FADREC.equals(current) ? screen : camera;
        if (target.getWidth() == 0) return;
        indicator.animate().cancel();
        if (indicator.getLayoutParams().width != target.getWidth()) {
            indicator.getLayoutParams().width = target.getWidth();
            indicator.requestLayout();
        }
        float x = left(target);
        if (animate) indicator.animate().x(x).setDuration(150).start();
        else indicator.setX(x);
    }

    private boolean touch(View item, MotionEvent event) {
        float delta = event.getRawX() - downX;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                indicator.animate().cancel();
                downX = event.getRawX();
                origin = indicator.getX();
                if (item.getContext() instanceof MainActivity activity) activity.setModePillDragActive(true);
                break;
            case MotionEvent.ACTION_MOVE:
                dragging |= Math.abs(delta) > slop;
                if (dragging) {
                    float min = Math.min(left(camera), left(screen));
                    float max = Math.max(left(camera), left(screen));
                    float x = origin + delta;
                    indicator.setX(x <= min + slop ? min : x >= max - slop ? max : x);
                }
                break;
            case MotionEvent.ACTION_UP:
                boolean moved = dragging;
                resetDrag();
                if (moved) {
                    float center = indicator.getX() + indicator.getWidth() / 2f;
                    choose(Math.abs(center - left(screen) - screen.getWidth() / 2f)
                            < Math.abs(center - left(camera) - camera.getWidth() / 2f));
                } else {
                    item.performClick();
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                resetDrag();
                align(true);
                break;
        }
        return true;
    }

    private void resetDrag() {
        dragging = false;
        if (camera.getContext() instanceof MainActivity activity) activity.setModePillDragActive(false);
    }

    private void choose(boolean rec) {
        String mode = rec ? Constants.MODE_FADREC : Constants.MODE_FADCAM;
        if (!mode.equals(current)) select.accept(mode);
        align(true);
    }
}
