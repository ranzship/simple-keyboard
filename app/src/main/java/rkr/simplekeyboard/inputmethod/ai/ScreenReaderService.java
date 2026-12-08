package rkr.simplekeyboard.inputmethod.ai;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ScreenReaderService extends AccessibilityService {
    public interface ScreenChangeListener {
        void onScreenContentChanged();
    }

    private static final int MAX_VISIBLE_QUESTIONS = 2;
    private static final Pattern QUESTION_NUM_PATTERN = Pattern.compile("^(?:soal\\s*|no\\.?\\s*)?(\\d{1,3})\\s*[.):\\-]\\s*(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern OPTION_PREFIX_PATTERN = Pattern.compile("^[A-Ea-e][.)]\\s+.*");
    private static ScreenReaderService instance;
    private static ScreenChangeListener listener;

    public static void setScreenChangeListener(ScreenChangeListener l) {
        listener = l;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (listener != null && event != null) {
            CharSequence pkg = event.getPackageName();
            if (pkg != null && "rkr.simplekeyboard.inputmethod".equals(pkg.toString())) {
                return;
            }
            int type = event.getEventType();
            if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                    || type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    || type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                listener.onScreenContentChanged();
            }
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (instance == this) instance = null;
    }

    public static boolean isConnected() {
        return instance != null;
    }

    public static String captureScreenText() {
        if (instance == null) return "";
        List<String> lines = new ArrayList<>();

        DisplayMetrics dm = instance.getResources().getDisplayMetrics();
        int screenBottomY = dm.heightPixels;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            List<AccessibilityWindowInfo> windows = instance.getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo win : windows) {
                    if (win == null) continue;
                    if (win.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        Rect imeBounds = new Rect();
                        win.getBoundsInScreen(imeBounds);
                        if (imeBounds.top > 150) {
                            screenBottomY = Math.min(screenBottomY, imeBounds.top + (int) (80 * dm.density));
                        }
                    }
                }
                for (AccessibilityWindowInfo win : windows) {
                    if (win == null) continue;
                    int type = win.getType();
                    if (type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                            || type == AccessibilityWindowInfo.TYPE_SYSTEM) {
                        continue;
                    }
                    AccessibilityNodeInfo root = win.getRoot();
                    if (root != null) {
                        CharSequence pkg = root.getPackageName();
                        if (pkg != null && !"rkr.simplekeyboard.inputmethod".equals(pkg.toString())) {
                            root.refresh();
                            String[] state = new String[]{"", ""};
                            int[] counters = new int[]{0, 0};
                            collectAllWebAndNativeText(root, screenBottomY, state, counters, lines);
                        }
                    }
                }
            }
        }

        if (lines.isEmpty()) {
            AccessibilityNodeInfo activeRoot = instance.getRootInActiveWindow();
            if (activeRoot != null) {
                CharSequence pkg = activeRoot.getPackageName();
                if (pkg == null || !"rkr.simplekeyboard.inputmethod".equals(pkg.toString())) {
                    activeRoot.refresh();
                    String[] state = new String[]{"", ""};
                    int[] counters = new int[]{0, 0};
                    collectAllWebAndNativeText(activeRoot, screenBottomY, state, counters, lines);
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(line);
        }
        return sb.toString();
    }

    private static String detectElementTypeTag(AccessibilityNodeInfo node, String clsLower) {
        String roleDesc = "";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            Bundle extras = node.getExtras();
            if (extras != null) {
                CharSequence rd = extras.getCharSequence("AccessibilityNodeInfo.roleDescription");
                if (rd != null) roleDesc = rd.toString().toLowerCase();
            }
        }

        if (clsLower.contains("checkbox") || roleDesc.contains("check box") || roleDesc.contains("kotak centang")) {
            return "[ELEMEN: KOTAK CENTANG / PGK]";
        }
        if (clsLower.contains("radiobutton") || roleDesc.contains("radio button") || roleDesc.contains("tombol radio")) {
            return "[ELEMEN: TOMBOL BULAT / PG]";
        }
        if (node.isEditable() || clsLower.contains("edittext")) {
            if (node.isMultiLine()) {
                return "[ELEMEN: PARAGRAF / URAIAN]";
            } else {
                return "[ELEMEN: ISIAN SINGKAT]";
            }
        }
        return "";
    }

    private static boolean collectAllWebAndNativeText(
            AccessibilityNodeInfo node,
            int viewportBottom,
            String[] state,
            int[] counters,
            List<String> out
    ) {
        if (node == null) return false;
        if (counters[0] > MAX_VISIBLE_QUESTIONS) return true;

        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);

        if (counters[0] >= 1 && bounds.height() > 0 && bounds.top > viewportBottom + 120) {
            return true;
        }

        String cls = node.getClassName() != null ? node.getClassName().toString().toLowerCase() : "";
        boolean isImg = cls.contains("image") || cls.contains("svg") || cls.contains("canvas");
        String uiTypeTag = detectElementTypeTag(node, cls);

        if (!isBrowserChromeUi(node)) {
            if (!uiTypeTag.isEmpty()) {
                if (!uiTypeTag.equals(state[0])) {
                    state[0] = uiTypeTag;
                    counters[1] = 0;
                    out.add(uiTypeTag);
                }
                if (uiTypeTag.contains("KOTAK CENTANG") || uiTypeTag.contains("TOMBOL BULAT")) {
                    state[1] = uiTypeTag;
                }
            }

            String textStr = node.getText() != null ? node.getText().toString().trim() : "";
            String descStr = node.getContentDescription() != null ? node.getContentDescription().toString().trim() : "";
            String hintStr = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.getHintText() != null)
                    ? node.getHintText().toString().trim() : "";
            String tooltipStr = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && node.getTooltipText() != null)
                    ? node.getTooltipText().toString().trim() : "";

            if (!textStr.isEmpty() && !isNoiseUiText(textStr)) {
                if (processLine(out, textStr, state, counters)) return true;
            }
            if (!descStr.isEmpty() && !descStr.equals(textStr) && !isNoiseUiText(descStr)) {
                if (processLine(out, isImg ? "[Gambar Soal]: " + descStr : descStr, state, counters)) return true;
            }
            if (!hintStr.isEmpty() && !hintStr.equals(textStr) && !hintStr.equals(descStr) && !isNoiseUiText(hintStr)) {
                if (processLine(out, hintStr, state, counters)) return true;
            }
            if (!tooltipStr.isEmpty() && !tooltipStr.equals(textStr) && !tooltipStr.equals(descStr) && !isNoiseUiText(tooltipStr)) {
                if (processLine(out, "[Keterangan Gambar]: " + tooltipStr, state, counters)) return true;
            }
        }

        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                if (collectAllWebAndNativeText(child, viewportBottom, state, counters, out)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isBrowserChromeUi(AccessibilityNodeInfo node) {
        String viewId = node.getViewIdResourceName();
        if (viewId != null) {
            String idLower = viewId.toLowerCase();
            if (idLower.contains("url_bar")
                    || idLower.contains("toolbar")
                    || idLower.contains("tab_switcher")
                    || idLower.contains("menu_button")
                    || idLower.contains("find_in_page")) {
                return true;
            }
        }
        return false;
    }

    private static boolean processLine(
            List<String> out,
            String rawLine,
            String[] state,
            int[] counters
    ) {
        Matcher m = QUESTION_NUM_PATTERN.matcher(rawLine);
        if (m.matches()) {
            counters[0]++;
            if (counters[0] > MAX_VISIBLE_QUESTIONS) {
                return true;
            }
            String qNum = m.group(1);
            String rest = m.group(2) != null ? m.group(2).trim() : "";
            state[0] = "";
            state[1] = "";
            counters[1] = 0;
            out.add("\n[SOAL NOMOR " + qNum + "] " + qNum + ". " + rest);
            return false;
        }

        String formatted = rawLine;
        if (!state[1].isEmpty() && !rawLine.startsWith("[")) {
            char optLetter = (char) ('A' + Math.min(counters[1], 25));
            counters[1]++;
            state[1] = "";
            if (!OPTION_PREFIX_PATTERN.matcher(rawLine).matches()) {
                formatted = optLetter + ". " + rawLine;
            }
        }

        if (!out.isEmpty() && out.get(out.size() - 1).equals(formatted)) {
            return false;
        }
        out.add(formatted);
        return false;
    }

    private static boolean isNoiseUiText(String s) {
        String lower = s.toLowerCase();
        return lower.equals("cari di halaman")
                || lower.equals("pertanyaan ini wajib diisi")
                || lower.equals("batalkan pilihan")
                || lower.equals("kirim")
                || lower.equals("kosongkan formulir")
                || lower.equals("jawaban anda")
                || lower.matches("^\\d+/\\d+$");
    }
                }
