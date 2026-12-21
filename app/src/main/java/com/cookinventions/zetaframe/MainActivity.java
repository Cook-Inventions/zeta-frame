package com.cookinventions.zetaframe;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.Ndef;
import android.provider.Settings;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity implements EditorView.Listener {

    private static final int REQ_PHOTO = 101, REQ_PERMS = 102, REQ_PERMS_ADD = 103;
    private static final String PREFS = "zetaframe", KEY_DARK = "dark";
    /** What a frame's NFC tag says about it: address, type, width, height, inks. */
    private static final Pattern TAG_INFO = Pattern.compile("([0-9A-Fa-f]{12}),(\\d+),(\\d+),(\\d+),([A-Za-z]+)");

    /** The four inks the panel can show. Pure values so they survive dithering untouched. */
    private static final int[] INKS = { Color.BLACK, Color.WHITE, 0xFFFF0000, 0xFFFFFF00 };
    private static final int BLUE = 0xFF1E88E5;

    private static final String[] EMOJI = {
            "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "💕", "💖", "💘",
            "😀", "😂", "😍", "🥰", "😎", "🤪", "😘", "🥳", "😭", "😡", "🤔", "😴",
            "👍", "👏", "🙌", "✌️", "🤘", "💪",
            "🎉", "🎂", "🎁", "🎈", "🎄", "🎃", "✨", "🔥", "⭐", "🌈", "☀️", "🌙", "❄️",
            "🐶", "🐱", "🐻", "🦊", "🐸", "🐢", "🦄", "🐝",
            "🍕", "🍔", "🍺", "☕", "🍩",
            "🚀", "🤖", "🎮", "🎸", "⚽", "🏔️", "🌲", "🌸", "💀", "👻", "💩"
    };

    private EditorView editor;
    private TextView status, title, btnUndo, btnDone, btnSend, btnPhoto, btnEdit, btnPreview, selEdit;
    private ProgressBar progress;
    private View homePanel, editPanel;
    private LinearLayout selBar;
    private FrameLayout optHost;
    private final TextView[] tabs = new TextView[4];
    private final View[] panels = new View[4];
    private int curTab = 0;
    private boolean editing, busy;
    private int stickerColor = 0xFFFF0000;
    private boolean stickerOutline = true;
    private GridLayout stickerGrid;
    private TextView eraserBtn, grayBtn;
    private Switch darkSwitch;
    private SwatchRow drawSwatches;

    private FrameBle ble;
    private FrameStore store;
    private TextView frameChip;
    private NfcAdapter nfc;
    private AlertDialog nfcDialog;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile byte[] pendingImage;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        setContentView(R.layout.activity_main);
        editor = findViewById(R.id.editor);
        status = findViewById(R.id.status);
        title = findViewById(R.id.title);
        progress = findViewById(R.id.progress);
        homePanel = findViewById(R.id.homePanel);
        editPanel = findViewById(R.id.editPanel);
        selBar = findViewById(R.id.selBar);
        optHost = findViewById(R.id.optHost);
        btnUndo = findViewById(R.id.btnUndo);
        btnDone = findViewById(R.id.btnDone);
        btnSend = findViewById(R.id.btnSend);
        btnPhoto = findViewById(R.id.btnPhoto);
        btnEdit = findViewById(R.id.btnEdit);
        btnPreview = findViewById(R.id.btnPreview);
        ble = new FrameBle(this);
        store = new FrameStore(this);
        frameChip = findViewById(R.id.frameChip);
        frameChip.setOnClickListener(v -> showFrames());
        refreshFrameChip();
        editor.setListener(this);

        try {   // Cook Inventions wordmark face
            ((TextView) findViewById(R.id.creditText)).setTypeface(Typeface.createFromAsset(getAssets(), "DejaVuSans.ttf"));
        } catch (Exception ignore) {}

        btnPhoto.setOnClickListener(v -> pickPhoto());
        btnEdit.setOnClickListener(v -> setMode(true));
        btnPreview.setOnClickListener(v -> showPreview());
        btnSend.setOnClickListener(v -> onSend());
        btnDone.setOnClickListener(v -> setMode(false));
        btnUndo.setOnClickListener(v -> { editor.undo(); styleGray(); });
        findViewById(R.id.logo).setOnClickListener(v -> showAbout());
        findViewById(R.id.credit).setOnClickListener(v -> showAbout());

        tabs[0] = findViewById(R.id.tabPhoto);
        tabs[1] = findViewById(R.id.tabDraw);
        tabs[2] = findViewById(R.id.tabText);
        tabs[3] = findViewById(R.id.tabStickers);
        for (int i = 0; i < 4; i++) { final int t = i; tabs[i].setOnClickListener(v -> selectTab(t)); }

        panels[0] = buildPhotoPanel();
        panels[1] = buildDrawPanel();
        panels[2] = buildTextPanel();
        panels[3] = buildStickerPanel();
        for (View p : panels) optHost.addView(p, new FrameLayout.LayoutParams(-1, -1));
        buildSelBar();

        darkSwitch = findViewById(R.id.darkSwitch);
        darkSwitch.setChecked((getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES);
        darkSwitch.setOnCheckedChangeListener((b, on) -> {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_DARK, on).apply();
            recreate();   // the document is carried across by onRetainNonConfigurationInstance
        });

        Object kept = getLastNonConfigurationInstance();
        if (kept instanceof Object[]) {
            Object[] k = (Object[]) kept;
            editor.restoreState(k[0]);
            curTab = (Integer) k[2];
            setMode((Boolean) k[1]);
        } else setMode(false);
    }

    /** Apply the saved light/dark choice before any resources load; dark mode is off by default. */
    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        SharedPreferences p = base.getSharedPreferences(PREFS, MODE_PRIVATE);
        Configuration c = new Configuration();   // light unless the switch has been turned on
        c.uiMode = p.getBoolean(KEY_DARK, false) ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        applyOverrideConfiguration(c);
    }

    @Override public Object onRetainNonConfigurationInstance() {
        return new Object[]{ editor.saveState(), editing, curTab };
    }

    // =====================================================================
    //  Small UI helpers
    // =====================================================================

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView pill(String text, int bg, int textColor) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(14);
        v.setTextColor(textColor);
        v.setGravity(Gravity.CENTER);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setBackgroundResource(bg);
        v.setPadding(dp(14), 0, dp(14), 0);
        v.setClickable(true);
        return v;
    }
    private TextView secondary(String text) { return pill(text, R.drawable.bg_secondary, getColor(R.color.ink)); }

    private LinearLayout.LayoutParams lp(int w, int h, float weight, int marginLeftDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.leftMargin = dp(marginLeftDp);
        return p;
    }
    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }
    private TextView hint(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12.5f);
        t.setTextColor(getColor(R.color.ink_soft));
        return t;
    }

    interface IntCb { void on(int value); }

    /** A row of the four ink colours with a selection ring. */
    private class SwatchRow {
        final LinearLayout view = row();
        final View[] dots = new View[INKS.length];
        int selected;
        SwatchRow(int initialColor, IntCb cb) {
            for (int i = 0; i < INKS.length; i++) {
                final int idx = i;
                View d = new View(MainActivity.this);
                dots[i] = d;
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(36), dp(36));
                p.rightMargin = dp(10);
                view.addView(d, p);
                if (INKS[i] == initialColor) selected = i;
                d.setOnClickListener(v -> { select(idx); cb.on(INKS[idx]); });
            }
            restyle();
        }
        void select(int idx) { selected = idx; restyle(); }
        void clearSelection() { selected = -1; restyle(); }
        void restyle() {
            for (int i = 0; i < dots.length; i++) {
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                g.setColor(INKS[i]);
                if (i == selected) g.setStroke(dp(3), BLUE);
                else g.setStroke(dp(1), 0xFFB8B2A7);
                dots[i].setBackground(g);
            }
        }
    }

    // =====================================================================
    //  Home <-> Edit
    // =====================================================================

    private void setMode(boolean edit) {
        editing = edit;
        homePanel.setVisibility(edit ? View.GONE : View.VISIBLE);
        editPanel.setVisibility(edit ? View.VISIBLE : View.GONE);
        btnUndo.setVisibility(edit ? View.VISIBLE : View.GONE);
        btnDone.setVisibility(edit ? View.VISIBLE : View.GONE);
        if (darkSwitch != null) darkSwitch.setVisibility(edit ? View.GONE : View.VISIBLE);
        title.setText(edit ? "Edit photo" : getString(R.string.app_name));
        if (edit) selectTab(editor.hasPhoto() ? curTab : Math.max(curTab, 1));
        else editor.setTool(EditorView.TOOL_NONE);
    }

    private void selectTab(int t) {
        curTab = t;
        styleGray();
        for (int i = 0; i < 4; i++) {
            boolean on = i == t;
            tabs[i].setBackgroundResource(on ? R.drawable.bg_tab_on : R.drawable.bg_tab_off);
            tabs[i].setTextColor(on ? getColor(R.color.on_ink) : getColor(R.color.ink_soft));
            panels[i].setVisibility(on ? View.VISIBLE : View.GONE);
        }
        editor.setTool(t == 0 ? EditorView.TOOL_PHOTO : t == 1 ? EditorView.TOOL_DRAW : EditorView.TOOL_OBJECTS);
        if (t < 2) selBar.setVisibility(View.INVISIBLE);
    }

    @Override public void onBackPressed() {
        if (editing) setMode(false); else super.onBackPressed();
    }

    @Override public void onSelectionChanged(EditorView.Item it) {
        selBar.setVisibility(it != null && editing ? View.VISIBLE : View.INVISIBLE);
        if (it != null && selEdit != null)
            selEdit.setVisibility(it.kind == EditorView.KIND_TEXT ? View.VISIBLE : View.GONE);
    }

    // =====================================================================
    //  Edit panels
    // =====================================================================

    private View buildPhotoPanel() {
        LinearLayout col = column();
        LinearLayout r = row();
        TextView fill = secondary("Fill"), fit = secondary("Fit"), rot = secondary("Rotate"), rep = secondary("Replace");
        r.addView(fill, lp(0, dp(44), 1, 0));
        r.addView(fit, lp(0, dp(44), 1, 8));
        r.addView(rot, lp(0, dp(44), 1, 8));
        r.addView(rep, lp(0, dp(44), 1, 8));
        fill.setOnClickListener(v -> { if (needPhoto()) editor.photoFill(); });
        fit.setOnClickListener(v -> { if (needPhoto()) editor.photoFit(); });
        rot.setOnClickListener(v -> { if (needPhoto()) editor.photoRotate(); });
        rep.setOnClickListener(v -> pickPhoto());
        col.addView(r, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout r2 = row();
        grayBtn = secondary("Grayscale");
        grayBtn.setOnClickListener(v -> { if (needPhoto()) { editor.setPhotoGray(!editor.isPhotoGray()); styleGray(); } });
        r2.addView(grayBtn, lp(-2, dp(40), 0, 0));
        TextView h = hint("The frame has no blue or green ink. If the colours look wrong, try grayscale.");
        h.setPadding(dp(12), 0, 0, 0);
        r2.addView(h, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(-1, -2);
        p2.topMargin = dp(10);
        col.addView(r2, p2);
        TextView h2 = hint("Drag the photo to move it. Pinch to zoom.");
        h2.setPadding(dp(2), dp(8), 0, 0);
        col.addView(h2);
        return col;
    }
    private void styleGray() {
        if (grayBtn == null) return;
        boolean on = editor.isPhotoGray();
        grayBtn.setText(on ? "Grayscale: on" : "Grayscale");
        grayBtn.setBackgroundResource(on ? R.drawable.bg_primary : R.drawable.bg_secondary);
        grayBtn.setTextColor(on ? getColor(R.color.on_ink) : getColor(R.color.ink));
    }
    private boolean needPhoto() {
        if (editor.hasPhoto()) return true;
        toast("Choose a photo first (Replace).");
        return false;
    }

    private View buildDrawPanel() {
        LinearLayout col = column();
        LinearLayout r1 = row();
        drawSwatches = new SwatchRow(Color.BLACK, c -> { editor.setPenColor(c); styleEraser(); });
        r1.addView(drawSwatches.view);
        View spacer = new View(this);
        r1.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
        eraserBtn = secondary("Eraser");
        r1.addView(eraserBtn, lp(-2, dp(38), 0, 0));
        TextView clear = secondary("Clear");
        r1.addView(clear, lp(-2, dp(38), 0, 8));
        eraserBtn.setOnClickListener(v -> {
            editor.setEraser(!editor.isEraser());
            if (editor.isEraser()) drawSwatches.clearSelection();
            else { drawSwatches.select(0); editor.setPenColor(Color.BLACK); }
            styleEraser();
        });
        clear.setOnClickListener(v -> editor.clearDrawing());
        col.addView(r1, new LinearLayout.LayoutParams(-1, dp(44)));

        LinearLayout r2 = row();
        r2.addView(hint("Thin"));
        SeekBar sb = new SeekBar(this);
        sb.setMax(58);
        sb.setProgress(8);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) { editor.setPenWidth(2 + p); }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        r2.addView(sb, new LinearLayout.LayoutParams(0, -2, 1));
        r2.addView(hint("Thick"));
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(-1, dp(44));
        p2.topMargin = dp(8);
        col.addView(r2, p2);
        editor.setPenColor(Color.BLACK);
        editor.setPenWidth(10);
        return col;
    }
    private void styleEraser() {
        boolean on = editor.isEraser();
        eraserBtn.setBackgroundResource(on ? R.drawable.bg_primary : R.drawable.bg_secondary);
        eraserBtn.setTextColor(on ? getColor(R.color.on_ink) : getColor(R.color.ink));
    }

    private View buildTextPanel() {
        LinearLayout col = column();
        TextView add = pill("Add text", R.drawable.bg_primary, getColor(R.color.on_ink));
        add.setOnClickListener(v -> showTextDialog(null));
        col.addView(add, new LinearLayout.LayoutParams(-1, dp(46)));
        TextView h = hint("Tap text to select it. Drag to move; pinch or twist with two fingers to resize and rotate. Choose from 8 fonts, 4 inks and an optional outline.");
        h.setPadding(dp(2), dp(10), 0, 0);
        col.addView(h);
        return col;
    }

    private View buildStickerPanel() {
        LinearLayout col = column();
        LinearLayout r1 = row();
        r1.addView(new SwatchRow(stickerColor, c -> { stickerColor = c; fillStickerGrid(); }).view);
        CheckBox ol = new CheckBox(this);
        ol.setText("Outline");
        ol.setChecked(stickerOutline);
        ol.setTextColor(getColor(R.color.ink_soft));
        ol.setOnCheckedChangeListener((b, on) -> { stickerOutline = on; fillStickerGrid(); });
        View spacer = new View(this);
        r1.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
        r1.addView(ol);
        col.addView(r1, new LinearLayout.LayoutParams(-1, dp(40)));

        HorizontalScrollView sc = new HorizontalScrollView(this);
        sc.setHorizontalScrollBarEnabled(false);
        stickerGrid = new GridLayout(this);
        stickerGrid.setRowCount(2);
        stickerGrid.setOrientation(GridLayout.VERTICAL);
        sc.addView(stickerGrid);
        col.addView(sc, new LinearLayout.LayoutParams(-1, dp(84)));
        fillStickerGrid();
        return col;
    }

    private void fillStickerGrid() {
        stickerGrid.removeAllViews();
        int cell = dp(42);
        for (int i = 0; i < EditorView.SHAPE_NAMES.length; i++) {
            final int shape = i;
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(shapeThumb(shape, dp(30)));
            iv.setScaleType(ImageView.ScaleType.CENTER);
            iv.setContentDescription(EditorView.SHAPE_NAMES[i]);
            iv.setBackgroundResource(R.drawable.bg_tab_off);
            iv.setOnClickListener(v -> {
                EditorView.Item it = new EditorView.Item();
                it.kind = EditorView.KIND_SHAPE;
                it.shape = shape; it.color = stickerColor; it.outline = stickerOutline; it.size = 150;
                editor.addItem(it);
            });
            stickerGrid.addView(iv, new ViewGroup.LayoutParams(cell, cell));
        }
        for (final String e : EMOJI) {
            TextView tv = new TextView(this);
            tv.setText(e);
            tv.setTextSize(24);
            tv.setTextColor(Color.BLACK);
            tv.setGravity(Gravity.CENTER);
            tv.setBackgroundResource(R.drawable.bg_tab_off);
            tv.setOnClickListener(v -> {
                EditorView.Item it = new EditorView.Item();
                it.kind = EditorView.KIND_EMOJI;
                it.text = e; it.size = 130;
                editor.addItem(it);
            });
            stickerGrid.addView(tv, new ViewGroup.LayoutParams(cell, cell));
        }
    }

    private Bitmap shapeThumb(int shape, int px) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.translate(px / 2f, px / 2f);
        c.scale(px / 2f * 0.84f, px / 2f * 0.84f);
        editor.drawShape(c, shape, stickerColor, true);   // thumbnails always outlined so every ink shows on the sheet
        return b;
    }

    private void buildSelBar() {
        TextView smaller = secondary("Smaller"), bigger = secondary("Bigger"), rot = secondary("Rotate");
        selEdit = secondary("Edit");
        TextView del = pill("Delete", R.drawable.bg_accent, Color.WHITE);
        selBar.addView(smaller, lp(0, -1, 1, 0));
        selBar.addView(bigger, lp(0, -1, 1, 6));
        selBar.addView(rot, lp(0, -1, 1, 6));
        selBar.addView(selEdit, lp(0, -1, 1, 6));
        selBar.addView(del, lp(0, -1, 1, 6));
        for (int i = 0; i < selBar.getChildCount(); i++) {
            TextView t = (TextView) selBar.getChildAt(i);
            t.setTextSize(13);
            t.setPadding(0, 0, 0, 0);
        }
        smaller.setOnClickListener(v -> editor.scaleSelected(0.85f));
        bigger.setOnClickListener(v -> editor.scaleSelected(1.18f));
        rot.setOnClickListener(v -> editor.rotateSelected(15f));
        selEdit.setOnClickListener(v -> { if (editor.getSelected() != null) showTextDialog(editor.getSelected()); });
        del.setOnClickListener(v -> editor.deleteSelected());
        selBar.setVisibility(View.INVISIBLE);
    }

    // =====================================================================
    //  Text dialog (new or edit)
    // =====================================================================

    private void showTextDialog(final EditorView.Item existing) {
        final int[] font = { existing != null ? existing.font : 0 };
        final int[] color = { existing != null ? existing.color : Color.BLACK };

        LinearLayout col = column();
        col.setPadding(dp(22), dp(10), dp(22), 0);

        final EditText in = new EditText(this);
        in.setHint("Type something");
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        in.setMinLines(1);
        in.setMaxLines(4);
        in.setTextSize(22);
        in.setTypeface(EditorView.font(font[0]));
        if (existing != null) { in.setText(existing.text); in.setSelection(existing.text.length()); }
        col.addView(in, new LinearLayout.LayoutParams(-1, -2));

        TextView l1 = hint("Font");
        l1.setPadding(0, dp(12), 0, dp(6));
        col.addView(l1);
        HorizontalScrollView sc = new HorizontalScrollView(this);
        sc.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = row();
        final TextView[] chipViews = new TextView[EditorView.FONT_NAMES.length];
        final Runnable restyle = () -> {
            for (int i = 0; i < chipViews.length; i++) {
                boolean on = i == font[0];
                chipViews[i].setBackgroundResource(on ? R.drawable.bg_primary : R.drawable.bg_secondary);
                chipViews[i].setTextColor(on ? getColor(R.color.on_ink) : getColor(R.color.ink));
            }
        };
        for (int i = 0; i < chipViews.length; i++) {
            final int idx = i;
            TextView chip = secondary(EditorView.FONT_NAMES[i]);
            chip.setTypeface(EditorView.font(i));
            chip.setTextSize(16);
            chip.setOnClickListener(v -> { font[0] = idx; in.setTypeface(EditorView.font(idx)); restyle.run(); });
            chipViews[i] = chip;
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(42));
            p.rightMargin = dp(8);
            chips.addView(chip, p);
        }
        restyle.run();
        sc.addView(chips);
        col.addView(sc);

        TextView l2 = hint("Ink");
        l2.setPadding(0, dp(12), 0, dp(6));
        col.addView(l2);
        col.addView(new SwatchRow(color[0], c -> color[0] = c).view);

        final CheckBox outline = new CheckBox(this);
        outline.setText("Outline (easier to read on top of a photo)");
        outline.setChecked(existing != null ? existing.outline : editor.hasPhoto());
        LinearLayout.LayoutParams po = new LinearLayout.LayoutParams(-2, -2);
        po.topMargin = dp(10);
        col.addView(outline, po);

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "Add text" : "Edit text")
                .setView(col)
                .setPositiveButton(existing == null ? "Add" : "Save", (d, w) -> {
                    String txt = in.getText().toString().trim();
                    if (txt.isEmpty()) return;
                    if (existing == null) {
                        EditorView.Item it = new EditorView.Item();
                        it.kind = EditorView.KIND_TEXT;
                        it.text = txt; it.font = font[0]; it.color = color[0]; it.outline = outline.isChecked();
                        it.size = 72;
                        editor.addItem(it);
                    } else {
                        editor.beginEdit();
                        existing.text = txt; existing.font = font[0]; existing.color = color[0];
                        existing.outline = outline.isChecked();
                        editor.invalidate();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // =====================================================================
    //  Photo
    // =====================================================================

    private void pickPhoto() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try { startActivityForResult(i, REQ_PHOTO); }
        catch (Exception e) { toast("No photo picker available."); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PHOTO && res == RESULT_OK && data != null && data.getData() != null) {
            Bitmap bmp = loadPhoto(data.getData(), 1800);
            if (bmp != null) {
                editor.setPhoto(bmp);
                styleGray();
                if (!editing) setStatus("Looking good. Edit it, or send it to the frame.");
            } else toast("Could not open that image.");
        }
    }

    /** Decode at a sensible size and honour the camera's EXIF rotation. */
    private Bitmap loadPhoto(Uri uri, int maxDim) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
            int sample = 1;
            while (o.outWidth / sample > maxDim || o.outHeight / sample > maxDim) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            d.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bmp;
            try (InputStream in = getContentResolver().openInputStream(uri)) { bmp = BitmapFactory.decodeStream(in, null, d); }
            if (bmp == null) return null;
            int deg = 0;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                int or = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                if (or == ExifInterface.ORIENTATION_ROTATE_90) deg = 90;
                else if (or == ExifInterface.ORIENTATION_ROTATE_180) deg = 180;
                else if (or == ExifInterface.ORIENTATION_ROTATE_270) deg = 270;
            } catch (Exception ignore) {}
            if (deg != 0) {
                Matrix m = new Matrix();
                m.postRotate(deg);
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            }
            return bmp;
        } catch (Exception e) { return null; }
    }

    // =====================================================================
    //  Preview + About
    // =====================================================================

    private void showPreview() {
        setStatus("Rendering preview…");
        final Bitmap src = editor.exportBitmap();
        new Thread(() -> {
            final Bitmap pv = ImagePipeline.preview(src);
            main.post(() -> {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(pv);
                iv.setAdjustViewBounds(true);
                iv.setPadding(dp(16), dp(12), dp(16), 0);
                new AlertDialog.Builder(this).setTitle("On the frame it will look like this")
                        .setView(iv).setPositiveButton("OK", null).show();
                setStatus("Preview ready.");
            });
        }).start();
    }

    private void showAbout() {
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(24), dp(24), dp(24), dp(4));
        ImageView gear = new ImageView(this);
        gear.setImageResource(R.drawable.ci_gear);
        col.addView(gear, new LinearLayout.LayoutParams(dp(96), dp(96)));
        TextView name = new TextView(this);
        name.setText("Cook Inventions");
        name.setTextSize(22);
        name.setTextColor(getColor(R.color.ink));
        name.setPadding(0, dp(10), 0, 0);
        try { name.setTypeface(Typeface.createFromAsset(getAssets(), "DejaVuSans.ttf")); } catch (Exception ignore) {}
        col.addView(name);
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignore) {}
        TextView t = hint(getString(R.string.app_name) + " " + ver
                + "\nA private, offline sender for your e-ink frame.\nNo accounts. No tracking. No cloud.\n\nAn independent project, not affiliated with or endorsed by the frame's manufacturer.");
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(10), 0, 0);
        col.addView(t);
        new AlertDialog.Builder(this).setView(col).setPositiveButton("OK", null).show();
    }

    // =====================================================================
    //  Send
    // =====================================================================

    private void onSend() {
        if (busy) return;
        if (store.selected() == null) { startAddFrame(); return; }
        if (!hasBtPerms()) { requestPermissions(neededPerms(), REQ_PERMS); return; }
        if (!ble.btReady()) { toast("Turn on Bluetooth first."); return; }
        setBusy(true);
        setStatus("Preparing the picture…");
        final Bitmap src = editor.exportBitmap();
        new Thread(() -> {
            pendingImage = ImagePipeline.buildPacked(src);
            main.post(this::sendToSelected);
        }).start();
    }

    private void sendToSelected() {
        final FrameStore.Frame f = store.selected();
        final BluetoothDevice d = f == null ? null : ble.deviceFor(f.mac);
        final byte[] img = pendingImage;
        if (d == null || img == null) { setBusy(false); setStatus("Add your frame first."); return; }
        progress.setProgress(0);
        setStatus("Connecting to " + f.name + "…");
        ble.sendImage(d, img, f.type, new FrameBle.Listener() {
            public void onStatus(String msg) { setStatus(msg); }
            public void onProgress(int sent, int total) { progress.setProgress((int) (100L * sent / total)); }
            public void onResult(int code, String detail) {
                setBusy(false);
                if (code == FrameBle.RESULT_ACCEPTED) {
                    setStatus("Sent to " + f.name + ". It takes a few seconds to refresh.");
                    toast("Sent!");
                } else if (code == FrameBle.RESULT_NO_CONNECTION) {
                    setStatus("Couldn't reach " + f.name + ". Make sure it's on and close by, then try again.");
                } else setStatus(detail);
            }
        });
    }

    // =====================================================================
    //  Frames: add by NFC tap, pick, rename, remove
    // =====================================================================

    private void refreshFrameChip() {
        FrameStore.Frame f = store.selected();
        frameChip.setText(f == null ? "Add your frame" : f.name + "  ▾");
    }

    private void showFrames() {
        if (busy) return;
        if (store.frames.isEmpty()) { startAddFrame(); return; }
        String[] names = new String[store.frames.size()];
        for (int i = 0; i < names.length; i++) names[i] = store.frames.get(i).name;
        new AlertDialog.Builder(this).setTitle("Your frames")
                .setSingleChoiceItems(names, store.selectedIndex(), (d, w) -> {
                    store.select(store.frames.get(w));
                    refreshFrameChip();
                    d.dismiss();
                })
                .setPositiveButton("Add a frame", (d, w) -> startAddFrame())
                .setNeutralButton("Rename / remove", (d, w) -> manageFrame())
                .setNegativeButton("Close", null)
                .show();
    }

    private void manageFrame() {
        final FrameStore.Frame f = store.selected();
        if (f == null) return;
        final EditText in = nameField(f.name);
        new AlertDialog.Builder(this).setTitle("Rename or remove").setView(wrap(in))
                .setPositiveButton("Save", (d, w) -> {
                    String n = in.getText().toString().trim();
                    if (!n.isEmpty()) { f.name = n; store.save(); refreshFrameChip(); }
                })
                .setNeutralButton("Remove", (d, w) -> { store.remove(f); refreshFrameChip(); })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private EditText nameField(String text) {
        EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        in.setText(text);
        in.setSelectAllOnFocus(true);
        return in;
    }
    private View wrap(View v) {
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(22), dp(8), dp(22), 0);
        f.addView(v, new FrameLayout.LayoutParams(-1, -2));
        return f;
    }

    private void startAddFrame() {
        nfc = NfcAdapter.getDefaultAdapter(this);
        if (nfc == null || !nfc.isEnabled()) {
            AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Add a frame")
                    .setMessage(nfc == null
                            ? "Frames are normally added by tapping the phone on them, but this phone has no NFC. You can search for the frame over Bluetooth instead."
                            : "Frames are added by tapping the phone on them. Turn on NFC, then try again.")
                    .setNegativeButton("Cancel", null)
                    .setNeutralButton("Search by Bluetooth", (d, w) -> scanAdd());
            if (nfc != null) b.setPositiveButton("NFC settings", (d, w) -> {
                try { startActivity(new Intent(Settings.ACTION_NFC_SETTINGS)); } catch (Exception ignore) {}
            });
            b.show();
            return;
        }
        nfcDialog = new AlertDialog.Builder(this).setTitle("Add a frame")
                .setMessage("Hold the back of your phone flat against the frame and slide it around slowly until the frame is found.\n\nWaiting for the frame…")
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Search by Bluetooth", (d, w) -> scanAdd())
                .setOnDismissListener(d -> { try { nfc.disableReaderMode(this); } catch (Exception ignore) {} })
                .show();
        nfc.enableReaderMode(this, this::onTag, NfcAdapter.FLAG_READER_NFC_A, null);
    }

    /** Called on a background thread when a tag touches the phone while the Add dialog is open. */
    private void onTag(Tag tag) {
        final String[] info = readTag(tag);
        main.post(() -> {
            if (nfcDialog == null || !nfcDialog.isShowing()) return;
            if (info == null) {
                nfcDialog.setMessage("That tag wasn't recognised as a frame. Hold the phone still against the frame and try again.\n\nWaiting for the frame…");
                return;
            }
            nfcDialog.dismiss();
            int w = Integer.parseInt(info[2]), h = Integer.parseInt(info[3]);
            if (w != ImagePipeline.W || h != ImagePipeline.H || !"BWRY".equalsIgnoreCase(info[4])) {
                new AlertDialog.Builder(this).setTitle("Different model")
                        .setMessage("This frame reports " + w + "×" + h + " " + info[4].toUpperCase()
                                + ". " + getString(R.string.app_name) + " currently supports the 480×800 black/white/red/yellow frame only.")
                        .setPositiveButton("OK", null).show();
                return;
            }
            askNameAndSave(info[0], Integer.parseInt(info[1]));
        });
    }

    private String[] readTag(Tag tag) {
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) return null;
        NdefMessage msg;
        try { ndef.connect(); msg = ndef.getNdefMessage(); }
        catch (Exception e) { msg = ndef.getCachedNdefMessage(); }
        finally { try { ndef.close(); } catch (Exception ignore) {} }
        if (msg == null) return null;
        for (NdefRecord r : msg.getRecords()) {
            Matcher m = TAG_INFO.matcher(new String(r.getPayload(), StandardCharsets.ISO_8859_1));
            if (m.find()) {
                String hex = m.group(1).toUpperCase();
                StringBuilder mac = new StringBuilder();
                for (int i = 0; i < 12; i += 2) { if (i > 0) mac.append(':'); mac.append(hex, i, i + 2); }
                return new String[]{ mac.toString(), m.group(2), m.group(3), m.group(4), m.group(5) };
            }
        }
        return null;
    }

    private void askNameAndSave(final String mac, final int type) {
        FrameStore.Frame known = store.find(mac);
        final EditText in = nameField(known != null ? known.name : "Frame " + (store.frames.size() + 1));
        new AlertDialog.Builder(this).setTitle(known != null ? "Frame already added" : "Frame found")
                .setMessage("Give it a name you'll recognise.")
                .setView(wrap(in))
                .setCancelable(false)
                .setPositiveButton("Save", (d, w) -> {
                    String n = in.getText().toString().trim();
                    store.add(n.isEmpty() ? "My frame" : n, mac, type);
                    refreshFrameChip();
                    setStatus("Frame saved. Choose a photo and send it.");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** No-NFC fallback: list nearby named Bluetooth devices and let the person pick the frame. */
    private void scanAdd() {
        if (!hasBtPerms()) { requestPermissions(neededPerms(), REQ_PERMS_ADD); return; }
        if (!ble.btReady()) { toast("Turn on Bluetooth first."); return; }
        final AlertDialog wait = new AlertDialog.Builder(this).setTitle("Searching…")
                .setMessage("Looking for nearby Bluetooth devices. Keep the frame switched on and close.")
                .setCancelable(false).show();
        final List<BluetoothDevice> found = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        ble.scan(6000, new FrameBle.ScanListener() {
            public void onDevice(BluetoothDevice dev, String name, int rssi) {
                if (!found.contains(dev)) { found.add(dev); names.add(name + "   " + dev.getAddress()); }
            }
            public void onScanDone(int count) {
                wait.dismiss();
                if (found.isEmpty()) { toast("Nothing found nearby."); return; }
                new AlertDialog.Builder(MainActivity.this).setTitle("Which one is the frame?")
                        .setItems(names.toArray(new String[0]), (d, w) -> askNameAndSave(found.get(w).getAddress(), 6))
                        .setNegativeButton("Cancel", null).show();
            }
        });
    }

    private String[] neededPerms() {
        if (Build.VERSION.SDK_INT >= 31)
            return new String[]{ "android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT" };
        return new String[]{ android.Manifest.permission.ACCESS_FINE_LOCATION };
    }
    private boolean hasBtPerms() {
        for (String p : neededPerms()) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_PERMS) {
            if (hasBtPerms()) onSend();
            else toast("Bluetooth permission is needed to reach the frame.");
        } else if (req == REQ_PERMS_ADD && hasBtPerms()) scanAdd();
    }

    private void setBusy(boolean b) {
        busy = b;
        progress.setVisibility(b ? View.VISIBLE : View.GONE);
        for (View v : new View[]{ btnSend, btnPhoto, btnEdit, btnPreview, frameChip }) {
            v.setEnabled(!b);
            v.setAlpha(b ? 0.45f : 1f);
        }
    }
    private void setStatus(String m) { status.setText(m); }
    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }

    @Override protected void onDestroy() { super.onDestroy(); if (ble != null) ble.close(); }
}
