package com.mrgregles.bsp_staff_panel.mods;

import java.net.URI;
import java.util.Locale;
import java.util.Map;

/**
 * Where Pterodactyl is and bsp-deployer's key (SU-248; D1046): the variables {@code PTERO_URL} (the Pterodactyl panel's
 * home-network address, never through Cloudflare Access) and {@code PTERO_DEPLOY_KEY} (bsp-deployer's Client API key),
 * read only from the environment, which Pterodactyl fills from BSP-Staff-Panel's variables. The key is never printed:
 * {@link #toString()} and {@link #whyNot()} name a variable, never its value.
 *
 * <p>Refused: an address that is not a plain {@code http(s)://host[:port]} (a path, a query or a user in it), and an
 * Application API key ({@code ptla_}), which acts as a Pterodactyl administrator: the MODS tab takes only a client key.
 */
public final class PteroSettings {
    private final String url, key, why;

    private PteroSettings(String url, String key, String why) {
        this.url = url;
        this.key = key;
        this.why = why;
    }

    public static PteroSettings fromEnv() {
        return from(System.getenv());
    }

    public static PteroSettings from(Map<String, String> env) {
        String u = env.getOrDefault("PTERO_URL", "").trim(), k = env.getOrDefault("PTERO_DEPLOY_KEY", "").trim();
        if (u.isEmpty() && k.isEmpty()) {
            return new PteroSettings("", "", "PTERO_URL and PTERO_DEPLOY_KEY are empty");
        }
        if (u.isEmpty()) {
            return new PteroSettings("", "", "PTERO_URL is empty");
        }
        if (k.isEmpty()) {
            return new PteroSettings("", "", "PTERO_DEPLOY_KEY is empty");
        }
        String base = base(u);
        if (base == null) {
            return new PteroSettings("", "", "PTERO_URL is not an address like http://192.168.1.20 or https://panel.example.com (no path after it)");
        }
        if (k.startsWith("ptla_")) {
            return new PteroSettings("", "", "PTERO_DEPLOY_KEY is an Application API key (ptla_), which acts as an administrator: use bsp-deployer's Client API key (ptlc_, from its Account › API Credentials)");
        }
        if (!(k.startsWith("ptlc_") ? k.length() > 10 : k.length() == 48) || !k.chars().allMatch(c -> c == '_' || Character.isLetterOrDigit(c) && c < 128)) {
            return new PteroSettings("", "", "PTERO_DEPLOY_KEY does not look like a Client API key (ptlc_ and letters and digits)");
        }
        return new PteroSettings(base, k, null);
    }

    /** {@code scheme://host[:port]} without a trailing slash, or null. */
    static String base(String u) {
        try {
            URI x = URI.create(u.endsWith("/") ? u.substring(0, u.length() - 1) : u);
            String scheme = x.getScheme() == null ? "" : x.getScheme().toLowerCase(Locale.ROOT);
            if (!(scheme.equals("http") || scheme.equals("https")) || x.getHost() == null || x.getUserInfo() != null || x.getQuery() != null
                    || x.getFragment() != null || (x.getPath() != null && !x.getPath().isEmpty())) {
                return null;
            }
            return scheme + "://" + x.getHost() + (x.getPort() > 0 ? ":" + x.getPort() : "");
        } catch (IllegalArgumentException bad) {
            return null;
        }
    }

    public boolean ready() {
        return why == null;
    }

    /** Why the MODS tab cannot reach Pterodactyl, naming variables only; null when ready. */
    public String whyNot() {
        return why;
    }

    public String url() {
        return url;
    }

    /** The key itself: only for {@link PteroClient}. */
    String key() {
        return key;
    }

    @Override
    public String toString() {
        return ready() ? "Pterodactyl at " + url + " with PTERO_DEPLOY_KEY set" : "Pterodactyl not set up: " + why;
    }
}
