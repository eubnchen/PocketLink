package com.pocketlink.host.shell;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lightweight UID 2000 (shell) helper invoked via:
 *   CLASSPATH=<apk> app_process / com.pocketlink.host.shell.KeyguardUiHelper
 *
 * Uses Android's UiAutomation.getWindows() directly in UID 2000 to locate the
 * SystemUI keyguard PIN keypad buttons (even when FLAG_SECURE blanks video capture),
 * verifies layout stability across two snapshots, and rejects SIM PIN/PUK,
 * anti-mistouch/pocket overlays, incoming calls, and non-SystemUI windows.
 */
public final class KeyguardUiHelper {
    public static final String END_MARKER = "__PL_END__";
    private static final int FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES = 1;
    private static final int STABILITY_DELAY_MS = 140;
    private static final int MAX_DRIFT_PX = 8;

    private static final class Point {
        final int x;
        final int y;

        Point(int x, int y) {
            this.x = x;
            this.y = y;
        }
    }

    private static final class Snapshot {
        String blockedStatus;
        String blockedDetail;
        String packageName = "";
        int screenWidth = 0;
        int screenHeight = 0;
        final Map<Character, Point> digits = new HashMap<>();
        Point enterButton;
        boolean hasPasswordField = false;
        final Set<String> seenPackages = new HashSet<>();
    }

    public static void main(String[] args) {
        HandlerThread thread = null;
        UiAutomation uiAutomation = null;
        try {
            try {
                if (Looper.getMainLooper() == null) {
                    Looper.prepareMainLooper();
                }
            } catch (Throwable ignored) {
            }
            thread = new HandlerThread("pl-keyguard-ui");
            thread.start();
            uiAutomation = connectUiAutomation(thread.getLooper());

            Snapshot first = captureSnapshot(uiAutomation);
            if (first.blockedStatus != null) {
                emitStatus(first.blockedStatus, first.blockedDetail, first);
                return;
            }

            if (first.digits.size() == 10) {
                Thread.sleep(STABILITY_DELAY_MS);
                clearAutomationCache(uiAutomation);
                Snapshot second = captureSnapshot(uiAutomation);
                if (second.blockedStatus != null) {
                    emitStatus(second.blockedStatus, second.blockedDetail, second);
                    return;
                }
                if (second.digits.size() == 10 && isLayoutStable(first.digits, second.digits)) {
                    emitKeypadReady(second);
                    return;
                }
                emitStatus("UNSTABLE", "digits_" + second.digits.size(), second);
                return;
            }

            if (first.hasPasswordField) {
                emitStatus("PASSWORD_FIELD", first.packageName, first);
                return;
            }

            emitStatus("NO_KEYPAD", "digits_" + first.digits.size(), first);
        } catch (Throwable t) {
            Throwable root = t.getCause() != null ? t.getCause() : t;
            System.out.println("STATUS=HELPER_ERROR");
            System.out.println("DETAIL=" + sanitize(root.getClass().getSimpleName()));
            System.out.println(END_MARKER);
            System.out.flush();
        } finally {
            if (uiAutomation != null) {
                try {
                    Method disconnect = UiAutomation.class.getDeclaredMethod("disconnect");
                    disconnect.setAccessible(true);
                    disconnect.invoke(uiAutomation);
                } catch (Throwable ignored) {
                }
            }
            if (thread != null) {
                try {
                    thread.quitSafely();
                } catch (Throwable ignored) {
                }
            }
            System.out.flush();
            System.exit(0);
        }
    }

    private static UiAutomation connectUiAutomation(Looper looper) throws Exception {
        Class<?> connImplClass = Class.forName("android.app.UiAutomationConnection");
        Constructor<?> connCtor = connImplClass.getDeclaredConstructor();
        connCtor.setAccessible(true);
        Object connection = connCtor.newInstance();

        Class<?> connInterface = Class.forName("android.app.IUiAutomationConnection");
        UiAutomation automation;
        try {
            Constructor<UiAutomation> uiCtor = UiAutomation.class.getDeclaredConstructor(Looper.class, connInterface);
            uiCtor.setAccessible(true);
            automation = uiCtor.newInstance(looper, connection);
        } catch (NoSuchMethodException e) {
            // Android 15+ multi-display constructor: UiAutomation(int displayId, Looper, IUiAutomationConnection)
            Constructor<UiAutomation> multiDisplayCtor =
                    UiAutomation.class.getDeclaredConstructor(int.class, Looper.class, connInterface);
            multiDisplayCtor.setAccessible(true);
            automation = multiDisplayCtor.newInstance(0, looper, connection);
        }

        try {
            Method connectWithFlags = UiAutomation.class.getDeclaredMethod("connect", int.class);
            connectWithFlags.setAccessible(true);
            connectWithFlags.invoke(automation, FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        } catch (NoSuchMethodException e) {
            Method connectNoArgs = UiAutomation.class.getDeclaredMethod("connect");
            connectNoArgs.setAccessible(true);
            connectNoArgs.invoke(automation);
        }

        AccessibilityServiceInfo info = automation.getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                    | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                    | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            automation.setServiceInfo(info);
        }
        return automation;
    }

    private static void clearAutomationCache(UiAutomation automation) {
        try {
            Method clearCache = UiAutomation.class.getMethod("clearCache");
            clearCache.invoke(automation);
        } catch (Throwable ignored) {
        }
    }

    private static Snapshot captureSnapshot(UiAutomation automation) {
        Snapshot snap = new Snapshot();
        List<AccessibilityWindowInfo> windows = automation.getWindows();
        if (windows == null || windows.isEmpty()) {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null) {
                Rect r = new Rect();
                root.getBoundsInScreen(r);
                snap.screenWidth = Math.max(snap.screenWidth, r.right);
                snap.screenHeight = Math.max(snap.screenHeight, r.bottom);
                String pkg = safeString(root.getPackageName());
                if (!pkg.isEmpty()) snap.seenPackages.add(pkg);
                inspectTree(root, pkg, isTrustedSystemPackage(pkg), snap);
                root.recycle();
            }
            return snap;
        }

        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        List<String> rootPkgs = new ArrayList<>();
        List<Boolean> rootTrusted = new ArrayList<>();

        for (AccessibilityWindowInfo win : windows) {
            if (win == null) continue;
            Rect winRect = new Rect();
            win.getBoundsInScreen(winRect);
            snap.screenWidth = Math.max(snap.screenWidth, winRect.right);
            snap.screenHeight = Math.max(snap.screenHeight, winRect.bottom);

            String title = safeString(win.getTitle());
            if (matchesSimBlocked(title)) {
                snap.blockedStatus = "BLOCKED_SIM_PIN";
                snap.blockedDetail = "win_title";
            } else if (matchesOverlayBlocked(title)) {
                snap.blockedStatus = "BLOCKED_OVERLAY";
                snap.blockedDetail = sanitize(title);
            }

            AccessibilityNodeInfo root = win.getRoot();
            if (root == null) continue;
            String pkg = safeString(root.getPackageName());
            if (!pkg.isEmpty()) snap.seenPackages.add(pkg);
            boolean trusted = isTrustedSystemPackage(pkg) || win.getType() == AccessibilityWindowInfo.TYPE_SYSTEM;
            roots.add(root);
            rootPkgs.add(pkg);
            rootTrusted.add(trusted);
        }

        try {
            if (snap.blockedStatus != null) return snap;
            for (int i = 0; i < roots.size(); i++) {
                inspectTree(roots.get(i), rootPkgs.get(i), rootTrusted.get(i), snap);
                if (snap.blockedStatus != null) return snap;
            }
        } finally {
            for (AccessibilityNodeInfo root : roots) {
                try {
                    root.recycle();
                } catch (Throwable ignored) {
                }
            }
        }
        return snap;
    }

    private static void inspectTree(
            AccessibilityNodeInfo node,
            String windowPkg,
            boolean trustedWindow,
            Snapshot snap
    ) {
        if (node == null || snap.blockedStatus != null) return;

        String pkg = safeString(node.getPackageName());
        if (pkg.isEmpty()) pkg = windowPkg;
        String text = safeString(node.getText());
        String desc = safeString(node.getContentDescription());
        String viewId = safeString(node.getViewIdResourceName());
        String cls = safeString(node.getClassName());
        boolean visible = node.isVisibleToUser();

        if (visible) {
            if (matchesSimBlocked(text) || matchesSimBlocked(desc) || matchesSimBlocked(viewId)) {
                snap.blockedStatus = "BLOCKED_SIM_PIN";
                snap.blockedDetail = sanitize(viewId.isEmpty() ? "sim_node" : viewId);
                return;
            }
            if (matchesOverlayBlocked(text) || matchesOverlayBlocked(desc) || matchesOverlayBlocked(viewId)) {
                snap.blockedStatus = "BLOCKED_OVERLAY";
                snap.blockedDetail = sanitize(viewId.isEmpty() ? "overlay_node" : viewId);
                return;
            }

            if (trustedWindow && isTrustedSystemPackage(pkg)) {
                Rect bounds = new Rect();
                node.getBoundsInScreen(bounds);
                int w = bounds.width();
                int h = bounds.height();
                if (bounds.left >= 0 && bounds.top >= 0 && w >= 24 && h >= 24
                        && (snap.screenWidth <= 0 || w <= snap.screenWidth / 2)) {
                    Character digit = detectDigit(text, desc, viewId, node);
                    if (digit != null && !snap.digits.containsKey(digit)) {
                        snap.digits.put(digit, new Point(bounds.centerX(), bounds.centerY()));
                        if (snap.packageName.isEmpty()) snap.packageName = pkg;
                    } else if (snap.enterButton == null && isEnterButton(text, desc, viewId, node)) {
                        snap.enterButton = new Point(bounds.centerX(), bounds.centerY());
                    }
                }
                if (node.isPassword() || cls.endsWith("EditText")) {
                    snap.hasPasswordField = true;
                    if (snap.packageName.isEmpty()) snap.packageName = pkg;
                }
            }
        }

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                inspectTree(child, pkg, trustedWindow, snap);
            } finally {
                try {
                    child.recycle();
                } catch (Throwable ignored) {
                }
            }
            if (snap.blockedStatus != null) return;
        }
    }

    private static Character detectDigit(String text, String desc, String viewId, AccessibilityNodeInfo node) {
        // 1. Check standard AOSP / HyperOS / OEM key view IDs first (e.g. key0..key9, digit_0..9, zero..nine)
        Character fromId = parseDigitViewId(viewId);
        if (fromId != null) return fromId;

        // 2. Check exact single-digit label or T9 digit+letters label ("2" or "2 ABC" / "2\nABC")
        if (!node.isClickable() && !isAncestorClickable(node, 5)) {
            return null;
        }
        Character fromDesc = parseDigitLabel(desc);
        if (fromDesc != null) return fromDesc;
        return parseDigitLabel(text);
    }

    private static Character parseDigitViewId(String viewId) {
        if (viewId == null || viewId.isEmpty()) return null;
        String lowerId = viewId.toLowerCase(Locale.US);
        int slash = lowerId.lastIndexOf('/');
        String localId = slash >= 0 ? lowerId.substring(slash + 1) : lowerId;
        if (localId.contains("clock") || localId.contains("time") || localId.contains("date")
                || localId.contains("battery") || localId.contains("hour") || localId.contains("min")
                || localId.contains("sec") || localId.contains("notification") || localId.contains("sim")) {
            return null;
        }
        if (localId.length() >= 4 && localId.length() <= 20) {
            char last = localId.charAt(localId.length() - 1);
            if (last >= '0' && last <= '9') {
                String prefix = localId.substring(0, localId.length() - 1);
                if (prefix.endsWith("key") || prefix.endsWith("key_")
                        || prefix.endsWith("digit") || prefix.endsWith("digit_")
                        || prefix.endsWith("num") || prefix.endsWith("num_")
                        || prefix.endsWith("number") || prefix.endsWith("number_")
                        || prefix.endsWith("numeric") || prefix.endsWith("numeric_")
                        || prefix.endsWith("btn") || prefix.endsWith("btn_")
                        || prefix.endsWith("pin") || prefix.endsWith("pin_")) {
                    return last;
                }
            }
        }
        String normalized = localId.startsWith("key_") ? localId.substring(4)
                : (localId.startsWith("pin_") ? localId.substring(4) : localId);
        switch (normalized) {
            case "zero": return '0';
            case "one": return '1';
            case "two": return '2';
            case "three": return '3';
            case "four": return '4';
            case "five": return '5';
            case "six": return '6';
            case "seven": return '7';
            case "eight": return '8';
            case "nine": return '9';
            default: return null;
        }
    }

    private static Character parseDigitLabel(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        if (s.length() == 1) {
            char c = s.charAt(0);
            return (c >= '0' && c <= '9') ? c : null;
        }
        // Handle Android/MIUI keypad labels like "2 ABC", "2\nABC", "7 PQRS"
        char first = s.charAt(0);
        if (first >= '0' && first <= '9' && s.length() <= 8) {
            String rest = s.substring(1).trim();
            if (!rest.isEmpty() && rest.length() <= 5) {
                boolean allLetters = true;
                for (int i = 0; i < rest.length(); i++) {
                    char c = rest.charAt(i);
                    if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '+')) {
                        allLetters = false;
                        break;
                    }
                }
                if (allLetters) return first;
            }
        }
        return null;
    }

    private static boolean isEnterButton(String text, String desc, String viewId, AccessibilityNodeInfo node) {
        if (!node.isClickable() && !isAncestorClickable(node, 3)) return false;
        String lowerId = viewId.toLowerCase(Locale.US);
        String lowerDesc = desc.toLowerCase(Locale.US);
        String lowerText = text.toLowerCase(Locale.US);
        return lowerId.contains("key_enter") || lowerId.contains("btn_confirm") || lowerId.contains("confirm")
                || lowerDesc.equals("enter") || lowerDesc.equals("ok") || lowerDesc.equals("confirm")
                || lowerDesc.contains("确定") || lowerDesc.contains("完成") || lowerDesc.contains("确认")
                || lowerText.equals("ok") || lowerText.equals("确定") || lowerText.equals("完成");
    }

    private static boolean isAncestorClickable(AccessibilityNodeInfo node, int maxDepth) {
        AccessibilityNodeInfo current = node.getParent();
        int depth = 0;
        while (current != null && depth < maxDepth) {
            boolean clickable = current.isClickable();
            AccessibilityNodeInfo next = clickable ? null : current.getParent();
            try {
                current.recycle();
            } catch (Throwable ignored) {
            }
            if (clickable) return true;
            current = next;
            depth++;
        }
        if (current != null) {
            try {
                current.recycle();
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static boolean isLayoutStable(Map<Character, Point> first, Map<Character, Point> second) {
        for (char d = '0'; d <= '9'; d++) {
            Point p1 = first.get(d);
            Point p2 = second.get(d);
            if (p1 == null || p2 == null) return false;
            if (Math.abs(p1.x - p2.x) > MAX_DRIFT_PX || Math.abs(p1.y - p2.y) > MAX_DRIFT_PX) {
                return false;
            }
        }
        return true;
    }

    private static boolean isTrustedSystemPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String lower = pkg.toLowerCase(Locale.US);
        return lower.equals("com.android.systemui")
                || lower.equals("android")
                || lower.startsWith("com.miui.keyguard")
                || lower.startsWith("com.xiaomi.keyguard")
                || lower.startsWith("com.miui.aod")
                || lower.startsWith("com.oplus.keyguard")
                || lower.startsWith("com.oplus.aod")
                || lower.startsWith("com.oplus.securitykeyboard")
                || lower.startsWith("com.coloros.keyguard")
                || lower.startsWith("com.coloros.aod")
                || lower.startsWith("com.coloros.securitykeyboard")
                || lower.startsWith("com.heytap.pictorial")
                || lower.startsWith("com.vivo.keyguard")
                || lower.startsWith("com.iqoo.keyguard")
                || lower.startsWith("com.huawei.keyguard")
                || lower.startsWith("com.hihonor.keyguard")
                || lower.startsWith("com.samsung.android.app.aodservice");
    }

    private static boolean matchesSimBlocked(String s) {
        if (s == null || s.isEmpty()) return false;
        String lower = s.toLowerCase(Locale.US);
        return lower.contains("sim_pin") || lower.contains("sim_puk")
                || lower.contains("simpin") || lower.contains("simpuk")
                || lower.contains("keyguard_sim") || lower.contains("sim卡")
                || lower.contains("puk码") || lower.contains("puk code")
                || lower.contains("sim pin");
    }

    private static boolean matchesOverlayBlocked(String s) {
        if (s == null || s.isEmpty()) return false;
        String lower = s.toLowerCase(Locale.US);
        return lower.contains("防误触") || lower.contains("请勿遮挡")
                || lower.contains("antimistouch") || lower.contains("mistouch")
                || lower.contains("pocket_mode") || lower.contains("pocketmode")
                || lower.contains("incall") || lower.contains("正在通话");
    }

    private static void emitKeypadReady(Snapshot snap) {
        StringBuilder digits = new StringBuilder();
        for (char d = '0'; d <= '9'; d++) {
            Point p = snap.digits.get(d);
            if (digits.length() > 0) digits.append(';');
            digits.append(d).append(':').append(p.x).append(',').append(p.y);
        }
        System.out.println("STATUS=KEYPAD_READY");
        System.out.println("SCREEN=" + snap.screenWidth + "x" + snap.screenHeight);
        System.out.println("PKG=" + sanitize(snap.packageName));
        System.out.println("DIGITS=" + digits);
        if (snap.enterButton != null) {
            System.out.println("ENTER=" + snap.enterButton.x + "," + snap.enterButton.y);
        }
        System.out.println(END_MARKER);
        System.out.flush();
    }

    private static void emitStatus(String status, String detail, Snapshot snap) {
        System.out.println("STATUS=" + status);
        System.out.println("DETAIL=" + sanitize(detail));
        System.out.println("SCREEN=" + snap.screenWidth + "x" + snap.screenHeight);
        if (!snap.seenPackages.isEmpty()) {
            StringBuilder pkgs = new StringBuilder();
            int count = 0;
            for (String p : snap.seenPackages) {
                if (count++ >= 4) break;
                if (pkgs.length() > 0) pkgs.append(',');
                pkgs.append(sanitize(p));
            }
            System.out.println("PKGS=" + pkgs);
        }
        System.out.println(END_MARKER);
        System.out.flush();
    }

    private static String safeString(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }

    private static String sanitize(String raw) {
        if (raw == null || raw.isEmpty()) return "none";
        StringBuilder sb = new StringBuilder(36);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-' || c == ':') {
                sb.append(c);
                if (sb.length() >= 36) break;
            }
        }
        return sb.length() == 0 ? "none" : sb.toString();
    }
}
