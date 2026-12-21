package com.cookinventions.zetaframe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayDeque;
import java.util.ArrayList;

/**
 * The 480x800 "frame document": a photo you can position, a freehand drawing layer,
 * and movable text / sticker objects. Everything lives in document pixels, so what
 * is on screen is exactly what gets exported and sent.
 */
public class EditorView extends View {

    public static final int DW = ImagePipeline.W, DH = ImagePipeline.H;

    public static final int TOOL_NONE = 0, TOOL_PHOTO = 1, TOOL_DRAW = 2, TOOL_OBJECTS = 3;
    public static final int KIND_TEXT = 0, KIND_EMOJI = 1, KIND_SHAPE = 2;

    public static final String[] FONT_NAMES =
            { "Bold", "Serif", "Script", "Casual", "Mono", "Condensed", "Heavy", "Light" };
    public static final String[] SHAPE_NAMES =
            { "Heart", "Star", "Dot", "Bubble", "Sun", "Bolt", "Paw", "Crown", "Flower", "Arrow", "Moon", "Cloud" };

    private static final Typeface[] FONTS = new Typeface[FONT_NAMES.length];
    public static Typeface font(int i) {
        if (i < 0 || i >= FONTS.length) i = 0;
        if (FONTS[i] == null) {
            switch (i) {
                case 1: FONTS[i] = Typeface.create("serif", Typeface.BOLD); break;
                case 2: FONTS[i] = Typeface.create("cursive", Typeface.BOLD); break;
                case 3: FONTS[i] = Typeface.create("casual", Typeface.NORMAL); break;
                case 4: FONTS[i] = Typeface.create("monospace", Typeface.BOLD); break;
                case 5: FONTS[i] = Typeface.create("sans-serif-condensed", Typeface.BOLD); break;
                case 6: FONTS[i] = Typeface.create("sans-serif-black", Typeface.NORMAL); break;
                case 7: FONTS[i] = Typeface.create("sans-serif-light", Typeface.NORMAL); break;
                default: FONTS[i] = Typeface.create("sans-serif", Typeface.BOLD);
            }
        }
        return FONTS[i];
    }

    /** One movable object: a text block, an emoji, or a solid shape sticker. */
    public static class Item {
        public int kind;
        public String text = "";
        public int color = Color.BLACK;
        public int font;
        public boolean outline;
        public int shape;
        public float x = DW / 2f, y = DH / 2f, size = 80f, rot;
        Item copy() {
            Item n = new Item();
            n.kind = kind; n.text = text; n.color = color; n.font = font; n.outline = outline;
            n.shape = shape; n.x = x; n.y = y; n.size = size; n.rot = rot;
            return n;
        }
    }

    public interface Listener { void onSelectionChanged(Item selected); }

    // ---- state ----------------------------------------------------------
    private Bitmap photo;
    private float pScale = 1f, pCx = DW / 2f, pCy = DH / 2f;
    private int pRot;
    private boolean photoGray;
    private Bitmap strokes;
    private Canvas strokesCv;
    private int strokesVersion;
    private final ArrayList<Item> items = new ArrayList<>();
    private Item selected;
    private Listener listener;
    private int tool = TOOL_NONE;

    private static class Snap {
        Bitmap strokes; int version;
        ArrayList<Item> items; int sel;
        float pScale, pCx, pCy; int pRot; boolean gray;
    }
    private final ArrayDeque<Snap> undo = new ArrayDeque<>();

    // ---- paints ---------------------------------------------------------
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chrome = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final ColorMatrixColorFilter GRAY;
    static { ColorMatrix m = new ColorMatrix(); m.setSaturation(0f); GRAY = new ColorMatrixColorFilter(m); }
    private final RectF dst = new RectF();
    private final RectF tmp = new RectF();
    private float viewScale = 1f;
    private final float density;

    private int penColor = Color.BLACK;
    private float penWidth = 10f;
    private boolean eraser;
    private float lastX, lastY;

    // gesture tracking (photo + objects)
    private float gFx, gFy, gSpan, gAngle;
    private boolean gReset, gMoved, gUndoPushed;
    private float downX, downY;

    public EditorView(Context c, AttributeSet a) {
        super(c, a);
        density = getResources().getDisplayMetrics().density;
        strokes = Bitmap.createBitmap(DW, DH, Bitmap.Config.ARGB_8888);
        strokesCv = new Canvas(strokes);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        textPaint.setTextAlign(Paint.Align.CENTER);
        selPaint.setStyle(Paint.Style.STROKE);
        selPaint.setColor(0xFF1E88E5);
        selPaint.setStrokeWidth(3f);
        selPaint.setPathEffect(new DashPathEffect(new float[]{ 10f, 7f }, 0));
    }

    public void setListener(Listener l) { listener = l; }

    // ---- public API -----------------------------------------------------

    public void setTool(int t) {
        tool = t;
        if (t != TOOL_OBJECTS) select(null);
        invalidate();
    }
    public int getTool() { return tool; }

    public boolean hasPhoto() { return photo != null; }
    public boolean isEmpty() { return photo == null && items.isEmpty() && strokesVersion == 0; }

    public void setPhoto(Bitmap b) {
        photo = b;
        pRot = 0;
        photoGray = false;
        photoFill();
    }

    private float photoW() { return (pRot % 180 == 0) ? photo.getWidth() : photo.getHeight(); }
    private float photoH() { return (pRot % 180 == 0) ? photo.getHeight() : photo.getWidth(); }

    /** Scale the photo to cover the whole frame (crops the overflow). */
    public void photoFill() {
        if (photo == null) return;
        pScale = Math.max(DW / photoW(), DH / photoH());
        pCx = DW / 2f; pCy = DH / 2f;
        invalidate();
    }
    /** Scale the photo to fit entirely inside the frame (white bars). */
    public void photoFit() {
        if (photo == null) return;
        pScale = Math.min(DW / photoW(), DH / photoH());
        pCx = DW / 2f; pCy = DH / 2f;
        invalidate();
    }
    public void photoRotate() {
        if (photo == null) return;
        pushUndo();
        pRot = (pRot + 90) % 360;
        photoFill();
    }

    /** Show (and send) the photo in greyscale. Drawing, text and stickers keep their inks. */
    public void setPhotoGray(boolean g) {
        if (g == photoGray) return;
        pushUndo();
        photoGray = g;
        invalidate();
    }
    public boolean isPhotoGray() { return photoGray; }

    public void setPenColor(int c) { penColor = c; eraser = false; }
    public void setPenWidth(float w) { penWidth = w; }
    public void setEraser(boolean e) { eraser = e; }
    public boolean isEraser() { return eraser; }

    public void clearDrawing() {
        pushUndo();
        strokes.eraseColor(Color.TRANSPARENT);
        strokesVersion++;
        invalidate();
    }

    public void addItem(Item it) {
        pushUndo();
        items.add(it);
        select(it);
        invalidate();
    }
    public Item getSelected() { return selected; }
    /** Call before changing fields of the selected item so the change can be undone. */
    public void beginEdit() { pushUndo(); }
    public void deleteSelected() {
        if (selected == null) return;
        pushUndo();
        items.remove(selected);
        select(null);
        invalidate();
    }
    public void scaleSelected(float k) {
        if (selected == null) return;
        pushUndo();
        selected.size = clamp(selected.size * k, 14f, 1200f);
        invalidate();
    }
    public void rotateSelected(float deg) {
        if (selected == null) return;
        pushUndo();
        selected.rot = (selected.rot + deg) % 360f;
        invalidate();
    }

    public boolean canUndo() { return !undo.isEmpty(); }
    public void undo() {
        Snap s = undo.pollLast();
        if (s == null) return;
        if (s.version != strokesVersion) {
            strokes = s.strokes.copy(Bitmap.Config.ARGB_8888, true);
            strokesCv = new Canvas(strokes);
            strokesVersion = s.version;
        }
        items.clear();
        items.addAll(s.items);
        pScale = s.pScale; pCx = s.pCx; pCy = s.pCy; pRot = s.pRot; photoGray = s.gray;
        select(s.sel >= 0 && s.sel < items.size() && tool == TOOL_OBJECTS ? items.get(s.sel) : null);
        invalidate();
    }

    private void pushUndo() {
        Snap s = new Snap();
        Snap top = undo.peekLast();
        s.strokes = (top != null && top.version == strokesVersion) ? top.strokes
                : strokes.copy(Bitmap.Config.ARGB_8888, false);
        s.version = strokesVersion;
        s.items = new ArrayList<>(items.size());
        for (Item it : items) s.items.add(it.copy());
        s.sel = items.indexOf(selected);
        s.pScale = pScale; s.pCx = pCx; s.pCy = pCy; s.pRot = pRot; s.gray = photoGray;
        undo.addLast(s);
        while (undo.size() > 12) undo.pollFirst();
        // the live list must not share Item objects with the snapshot
        // (snapshot holds copies; live objects stay as they are)
    }

    /** Render the finished 480x800 picture for the e-ink pipeline. */
    public Bitmap exportBitmap() {
        Bitmap out = Bitmap.createBitmap(DW, DH, Bitmap.Config.ARGB_8888);
        drawDoc(new Canvas(out), false);
        return out;
    }

    /** Hand the whole document to a recreated activity (e.g. after a theme switch). */
    public Object saveState() {
        return new Object[]{ photo, pScale, pCx, pCy, pRot, strokes, strokesVersion,
                new ArrayList<>(items), new ArrayDeque<>(undo), photoGray };
    }
    @SuppressWarnings("unchecked")
    public void restoreState(Object o) {
        if (!(o instanceof Object[])) return;
        Object[] a = (Object[]) o;
        photo = (Bitmap) a[0];
        pScale = (Float) a[1]; pCx = (Float) a[2]; pCy = (Float) a[3]; pRot = (Integer) a[4];
        strokes = (Bitmap) a[5];
        strokesCv = new Canvas(strokes);
        strokesVersion = (Integer) a[6];
        items.clear(); items.addAll((ArrayList<Item>) a[7]);
        undo.clear(); undo.addAll((ArrayDeque<Snap>) a[8]);
        photoGray = (Boolean) a[9];
        selected = null;
        invalidate();
    }

    // ---- rendering ------------------------------------------------------

    private void drawDoc(Canvas c, boolean onScreen) {
        c.drawColor(Color.WHITE);
        if (photo != null) {
            c.save();
            c.translate(pCx, pCy);
            c.rotate(pRot);
            c.scale(pScale, pScale);
            bmpPaint.setColorFilter(photoGray ? GRAY : null);
            c.drawBitmap(photo, -photo.getWidth() / 2f, -photo.getHeight() / 2f, bmpPaint);
            c.restore();
        } else if (onScreen && items.isEmpty() && strokesVersion == 0) {
            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setStyle(Paint.Style.FILL);
            textPaint.setColor(0xFF9A948A);
            textPaint.setTextSize(26f);
            c.drawText("Choose a photo", DW / 2f, DH / 2f - 8f, textPaint);
            textPaint.setTextSize(19f);
            c.drawText("or start drawing on a blank frame", DW / 2f, DH / 2f + 24f, textPaint);
        }
        c.drawBitmap(strokes, 0, 0, null);
        for (Item it : items) drawItem(c, it);
    }

    private static int contrast(int color) {
        int lum = (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000;
        return lum > 140 ? Color.BLACK : Color.WHITE;
    }

    private void drawItem(Canvas c, Item it) {
        c.save();
        c.translate(it.x, it.y);
        c.rotate(it.rot);
        if (it.kind == KIND_SHAPE) {
            float s = it.size / 2f;
            c.scale(s, s);
            drawShape(c, it.shape, it.color, it.outline);
        } else {
            boolean emoji = it.kind == KIND_EMOJI;
            textPaint.setTypeface(emoji ? Typeface.DEFAULT : font(it.font));
            textPaint.setTextSize(it.size);
            String[] lines = it.text.split("\n", -1);
            float lh = it.size * 1.15f;
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float y = -(lh * lines.length) / 2f + lh / 2f - (fm.ascent + fm.descent) / 2f;
            for (String ln : lines) {
                if (it.outline && !emoji) {
                    textPaint.setStyle(Paint.Style.STROKE);
                    textPaint.setStrokeJoin(Paint.Join.ROUND);
                    textPaint.setStrokeWidth(Math.max(3f, it.size * 0.16f));
                    textPaint.setColor(contrast(it.color));
                    c.drawText(ln, 0, y, textPaint);
                }
                textPaint.setStyle(Paint.Style.FILL);
                textPaint.setColor(emoji ? Color.BLACK : it.color);
                c.drawText(ln, 0, y, textPaint);
                y += lh;
            }
        }
        c.restore();
    }

    /** Draw a shape sticker in a unit box (-1..1); the caller sets the scale. */
    public void drawShape(Canvas c, int shape, int color, boolean outline) {
        Path p = shapePath(shape);
        if (outline) {
            line.setColor(contrast(color));
            line.setStrokeWidth(0.16f);
            c.drawPath(p, line);
        }
        fill.setColor(color);
        c.drawPath(p, fill);
    }

    private static final Path[] SHAPES = new Path[SHAPE_NAMES.length];
    private static Path poly(float... xy) {
        Path p = new Path();
        p.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
        p.close();
        return p;
    }
    public static Path shapePath(int s) {
        if (s < 0 || s >= SHAPES.length) s = 0;
        if (SHAPES[s] != null) return SHAPES[s];
        Path p = new Path();
        switch (s) {
            case 0: // heart
                p.moveTo(0f, 0.92f);
                p.cubicTo(-1.35f, -0.05f, -0.78f, -1.12f, 0f, -0.38f);
                p.cubicTo(0.78f, -1.12f, 1.35f, -0.05f, 0f, 0.92f);
                p.close();
                break;
            case 1: { // star
                for (int i = 0; i < 10; i++) {
                    double a = Math.toRadians(-90 + i * 36);
                    float r = (i % 2 == 0) ? 1f : 0.44f;
                    float x = (float) (r * Math.cos(a)), y = (float) (r * Math.sin(a));
                    if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
                }
                p.close();
                break;
            }
            case 2: p.addCircle(0, 0, 0.9f, Path.Direction.CW); break;
            case 3: { // speech bubble
                p.addRoundRect(new RectF(-1f, -0.8f, 1f, 0.42f), 0.3f, 0.3f, Path.Direction.CW);
                p.op(poly(-0.55f, 0.3f, -0.62f, 0.98f, 0.05f, 0.3f), Path.Op.UNION);
                break;
            }
            case 4: { // sun
                p.addCircle(0, 0, 0.5f, Path.Direction.CW);
                for (int i = 0; i < 8; i++) {
                    double a = Math.toRadians(i * 45);
                    double l = a - 0.2, r = a + 0.2;
                    p.op(poly((float) (0.64 * Math.cos(l)), (float) (0.64 * Math.sin(l)),
                              (float) Math.cos(a), (float) Math.sin(a),
                              (float) (0.64 * Math.cos(r)), (float) (0.64 * Math.sin(r))), Path.Op.UNION);
                }
                break;
            }
            case 5: p = poly(0.2f, -1f, -0.62f, 0.12f, -0.05f, 0.12f, -0.25f, 1f, 0.62f, -0.22f, 0.05f, -0.22f); break;
            case 6: { // paw
                p.addOval(new RectF(-0.55f, -0.05f, 0.55f, 0.9f), Path.Direction.CW);
                p.addCircle(-0.72f, -0.18f, 0.22f, Path.Direction.CW);
                p.addCircle(-0.28f, -0.62f, 0.25f, Path.Direction.CW);
                p.addCircle(0.28f, -0.62f, 0.25f, Path.Direction.CW);
                p.addCircle(0.72f, -0.18f, 0.22f, Path.Direction.CW);
                break;
            }
            case 7: p = poly(-0.92f, 0.62f, -0.92f, -0.45f, -0.46f, 0.05f, 0f, -0.75f, 0.46f, 0.05f, 0.92f, -0.45f, 0.92f, 0.62f); break;
            case 8: { // flower
                for (int i = 0; i < 6; i++) {
                    double a = Math.toRadians(i * 60);
                    Path petal = new Path();
                    petal.addCircle((float) (0.58 * Math.cos(a)), (float) (0.58 * Math.sin(a)), 0.4f, Path.Direction.CW);
                    p.op(petal, Path.Op.UNION);
                }
                Path hole = new Path();
                hole.addCircle(0, 0, 0.24f, Path.Direction.CW);
                p.op(hole, Path.Op.DIFFERENCE);
                break;
            }
            case 9: p = poly(-1f, -0.3f, 0.2f, -0.3f, 0.2f, -0.78f, 1f, 0f, 0.2f, 0.78f, 0.2f, 0.3f, -1f, 0.3f); break;
            case 10: { // moon
                p.addCircle(0, 0, 0.92f, Path.Direction.CW);
                Path cut = new Path();
                cut.addCircle(0.42f, -0.22f, 0.78f, Path.Direction.CW);
                p.op(cut, Path.Op.DIFFERENCE);
                break;
            }
            default: { // cloud
                p.addRoundRect(new RectF(-0.95f, 0.0f, 0.95f, 0.62f), 0.31f, 0.31f, Path.Direction.CW);
                Path a = new Path(); a.addCircle(-0.35f, -0.02f, 0.42f, Path.Direction.CW); p.op(a, Path.Op.UNION);
                Path b = new Path(); b.addCircle(0.28f, -0.18f, 0.52f, Path.Direction.CW); p.op(b, Path.Op.UNION);
            }
        }
        SHAPES[s] = p;
        return p;
    }

    /** Half width / half height of an item's box in document pixels (unrotated). */
    private void halfExtents(Item it, float[] out) {
        if (it.kind == KIND_SHAPE) { out[0] = out[1] = it.size / 2f; }
        else {
            textPaint.setTypeface(it.kind == KIND_EMOJI ? Typeface.DEFAULT : font(it.font));
            textPaint.setTextSize(it.size);
            String[] lines = it.text.split("\n", -1);
            float w = 0;
            for (String ln : lines) w = Math.max(w, textPaint.measureText(ln));
            out[0] = w / 2f;
            out[1] = it.size * 1.15f * lines.length / 2f;
        }
        out[0] = Math.max(out[0], 26f);
        out[1] = Math.max(out[1], 26f);
    }

    @Override protected void onDraw(Canvas c) {
        float m = 12f * density;                       // frame bezel thickness
        float vw = getWidth(), vh = getHeight();
        viewScale = Math.min((vw - 2 * m) / DW, (vh - 2 * m - 6 * density) / DH);
        if (viewScale <= 0) return;
        float w = DW * viewScale, h = DH * viewScale;
        float l = (vw - w) / 2f, t = (vh - h) / 2f - 2 * density;
        dst.set(l, t, l + w, t + h);

        // soft shadow + dark bezel, like the real frame
        chrome.setStyle(Paint.Style.FILL);
        chrome.setColor(0x26000000);
        tmp.set(dst.left - m, dst.top - m + 5 * density, dst.right + m, dst.bottom + m + 5 * density);
        c.drawRoundRect(tmp, 10 * density, 10 * density, chrome);
        chrome.setColor(getContext().getColor(R.color.bezel));
        tmp.set(dst.left - m, dst.top - m, dst.right + m, dst.bottom + m);
        c.drawRoundRect(tmp, 8 * density, 8 * density, chrome);

        c.save();
        c.clipRect(dst);
        c.translate(dst.left, dst.top);
        c.scale(viewScale, viewScale);
        drawDoc(c, true);
        if (selected != null && tool == TOOL_OBJECTS) {
            float[] he = new float[2];
            halfExtents(selected, he);
            c.save();
            c.translate(selected.x, selected.y);
            c.rotate(selected.rot);
            c.drawRect(-he[0] - 8, -he[1] - 8, he[0] + 8, he[1] + 8, selPaint);
            c.restore();
        }
        c.restore();
    }

    // ---- touch ----------------------------------------------------------

    private float docX(float vx) { return (vx - dst.left) / viewScale; }
    private float docY(float vy) { return (vy - dst.top) / viewScale; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (tool == TOOL_NONE || viewScale <= 0) return false;
        if (tool == TOOL_DRAW) return touchDraw(e);
        return touchTransform(e);
    }

    private boolean touchDraw(MotionEvent e) {
        float x = docX(e.getX()), y = docY(e.getY());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pushUndo();
                strokesVersion++;
                pen.setStrokeWidth(eraser ? Math.max(penWidth * 2f, 16f) : penWidth);
                pen.setColor(penColor);
                pen.setXfermode(eraser ? new PorterDuffXfermode(PorterDuff.Mode.CLEAR) : null);
                strokesCv.drawPoint(x, y, pen);
                lastX = x; lastY = y;
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getHistorySize(); i++) {
                    float hx = docX(e.getHistoricalX(i)), hy = docY(e.getHistoricalY(i));
                    strokesCv.drawLine(lastX, lastY, hx, hy, pen);
                    lastX = hx; lastY = hy;
                }
                strokesCv.drawLine(lastX, lastY, x, y, pen);
                lastX = x; lastY = y;
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                return true;
        }
        return true;
    }

    /** Drag / pinch / twist for the photo (PHOTO tool) or the selected object (OBJECTS tool). */
    private boolean touchTransform(MotionEvent e) {
        int n = e.getPointerCount();
        float fx = 0, fy = 0;
        for (int i = 0; i < n; i++) { fx += docX(e.getX(i)); fy += docY(e.getY(i)); }
        fx /= n; fy /= n;
        float span = 0, angle = 0;
        if (n >= 2) {
            float dx = docX(e.getX(1)) - docX(e.getX(0)), dy = docY(e.getY(1)) - docY(e.getY(0));
            span = (float) Math.hypot(dx, dy);
            angle = (float) Math.toDegrees(Math.atan2(dy, dx));
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = fx; downY = fy;
                gMoved = false; gUndoPushed = false; gReset = true;
                if (tool == TOOL_OBJECTS) select(hit(fx, fy));
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
                gReset = true;
                break;
            case MotionEvent.ACTION_MOVE: {
                if (gReset) { gFx = fx; gFy = fy; gSpan = span; gAngle = angle; gReset = false; break; }
                if (!gMoved && n == 1 && Math.hypot(fx - downX, fy - downY) < 6f) break;
                boolean target = (tool == TOOL_PHOTO) ? photo != null : selected != null;
                if (!target) break;
                if (!gUndoPushed) { pushUndo(); gUndoPushed = true; }
                gMoved = true;
                float dx = fx - gFx, dy = fy - gFy;
                float k = (n >= 2 && gSpan > 20f && span > 20f) ? span / gSpan : 1f;
                if (tool == TOOL_PHOTO) {
                    float ns = clamp(pScale * k, 0.02f, 40f);
                    k = ns / pScale;
                    pScale = ns;
                    pCx = fx + (pCx - gFx) * k;
                    pCy = fy + (pCy - gFy) * k;
                } else {
                    selected.x = clamp(selected.x + dx, 0, DW);
                    selected.y = clamp(selected.y + dy, 0, DH);
                    selected.size = clamp(selected.size * k, 14f, 1200f);
                    if (n >= 2) {
                        float da = angle - gAngle;
                        if (da > 180) da -= 360; else if (da < -180) da += 360;
                        selected.rot += da;
                    }
                }
                gFx = fx; gFy = fy; gSpan = span; gAngle = angle;
                invalidate();
                break;
            }
        }
        return true;
    }

    private Item hit(float x, float y) {
        float[] he = new float[2];
        for (int i = items.size() - 1; i >= 0; i--) {
            Item it = items.get(i);
            halfExtents(it, he);
            double a = Math.toRadians(-it.rot);
            float dx = x - it.x, dy = y - it.y;
            float lx = (float) (dx * Math.cos(a) - dy * Math.sin(a));
            float ly = (float) (dx * Math.sin(a) + dy * Math.cos(a));
            if (Math.abs(lx) <= he[0] + 14 && Math.abs(ly) <= he[1] + 14) return it;
        }
        return null;
    }

    private void select(Item it) {
        if (selected == it) return;
        selected = it;
        if (listener != null) listener.onSelectionChanged(it);
        invalidate();
    }

    private static float clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
