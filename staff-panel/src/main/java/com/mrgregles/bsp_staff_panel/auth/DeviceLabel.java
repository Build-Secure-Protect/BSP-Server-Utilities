package com.mrgregles.bsp_staff_panel.auth;

/**
 * A trusted device's name in plain words, from its browser's User-Agent (D999): "Safari on iPhone", "Chrome on Windows".
 * Only for staff to tell their devices apart: it is never checked, as any browser can send any User-Agent.
 */
public final class DeviceLabel {
    public static final int MAX = 64;

    private DeviceLabel() {
    }

    public static String of(String userAgent) {
        String ua = userAgent == null ? "" : userAgent;
        String browser = browser(ua), system = system(ua);
        String label = browser.isEmpty() && system.isEmpty() ? "A browser"
                : browser.isEmpty() ? "A browser on " + system
                : system.isEmpty() ? browser
                : browser + " on " + system;
        return label.length() > MAX ? label.substring(0, MAX) : label;
    }

    /** The browser, in the order that tells them apart: Edge, Opera and Samsung's say Chrome too, Chrome says Safari too. */
    static String browser(String ua) {
        if (ua.contains("Edg/") || ua.contains("EdgA/") || ua.contains("EdgiOS/")) {
            return "Edge";
        }
        if (ua.contains("OPR/") || ua.contains("OPiOS/")) {
            return "Opera";
        }
        if (ua.contains("SamsungBrowser/")) {
            return "Samsung Internet";
        }
        if (ua.contains("Firefox/") || ua.contains("FxiOS/")) {
            return "Firefox";
        }
        if (ua.contains("CriOS/") || ua.contains("Chrome/")) {
            return "Chrome";
        }
        if (ua.contains("Safari/")) {
            return "Safari";
        }
        return "";
    }

    /** The system; iPhone and iPad before Mac, Android before Linux, as their User-Agents name both. */
    static String system(String ua) {
        if (ua.contains("iPhone")) {
            return "iPhone";
        }
        if (ua.contains("iPad")) {
            return "iPad";
        }
        if (ua.contains("Android")) {
            return "Android";
        }
        if (ua.contains("Windows")) {
            return "Windows";
        }
        if (ua.contains("CrOS")) {
            return "ChromeOS";
        }
        if (ua.contains("Macintosh") || ua.contains("Mac OS X")) {
            return "Mac";
        }
        if (ua.contains("Linux")) {
            return "Linux";
        }
        return "";
    }
}
