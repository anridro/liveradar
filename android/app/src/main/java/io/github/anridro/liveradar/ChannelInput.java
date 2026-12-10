package io.github.anridro.liveradar;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Разбор ссылок и ников (как в расширении). */
public final class ChannelInput {
    private ChannelInput() { }

    static final Pattern HANDLE_RE = Pattern.compile("^[\\p{L}\\p{N}_.\\-·]{1,100}$");
    static final Pattern CHANNEL_ID_RE = Pattern.compile("^UC[\\w-]{22}$");
    static final Pattern TWITCH_LOGIN_RE = Pattern.compile("^[a-z0-9_]{2,25}$", Pattern.CASE_INSENSITIVE);
    static final Pattern KICK_SLUG_RE = Pattern.compile("^[a-z0-9_-]{2,40}$", Pattern.CASE_INSENSITIVE);
    static final Pattern PREFIX_RE = Pattern.compile("^(twitch|tw|kick)\\s*[:/]\\s*@?([^\\s/]+)$", Pattern.CASE_INSENSITIVE);

    static final Set<String> TWITCH_RESERVED = new HashSet<>(Arrays.asList("directory", "videos", "settings", "search",
            "p", "downloads", "jobs", "subscriptions", "inventory", "wallet", "drops", "friends", "messages", "turbo",
            "prime", "store", "login", "signup"));
    static final Set<String> KICK_RESERVED = new HashSet<>(Arrays.asList("categories", "category", "browse",
            "following", "search", "settings", "dashboard", "video", "videos", "clips", "login", "signup",
            "terms-of-service", "privacy-policy"));

    static Channel twitch(String login) {
        String l = login.toLowerCase(Locale.ROOT);
        return new Channel("twitch:" + l, "https://www.twitch.tv/" + l, "twitch/" + l, "twitch");
    }

    static Channel kick(String slug) {
        String s = slug.toLowerCase(Locale.ROOT);
        return new Channel("kick:" + s, "https://kick.com/" + s, "kick/" + s, "kick");
    }

    static Channel youtubeHandle(String handle) {
        String h = "@" + handle.replaceFirst("^@", "");
        String enc;
        try {
            enc = "@" + URLEncoder.encode(h.substring(1), "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            enc = h;
        }
        return new Channel(h, "https://www.youtube.com/" + enc + "/streams", h, "youtube");
    }

    static Channel youtubeId(String id) {
        return new Channel("channel/" + id, "https://www.youtube.com/channel/" + id + "/streams", "channel/" + id, "youtube");
    }

    private static String decode(String p) {
        try {
            return URLDecoder.decode(p, "UTF-8");
        } catch (Exception e) {
            return p;
        }
    }

    /** Возвращает канал, канал с resolveUrl (для /c/ и /user/) или null. */
    public static Channel normalize(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return null;

        Matcher pm = PREFIX_RE.matcher(s);
        if (pm.matches()) {
            String name = pm.group(2);
            boolean tw = pm.group(1).toLowerCase(Locale.ROOT).startsWith("tw");
            if (tw) return TWITCH_LOGIN_RE.matcher(name).matches() ? twitch(name) : null;
            return KICK_SLUG_RE.matcher(name).matches() ? kick(name) : null;
        }

        if (CHANNEL_ID_RE.matcher(s).matches()) return youtubeId(s);

        boolean looksUrl = s.matches("(?i)^https?://.*") || s.matches("(?i)^([\\w-]+\\.)*(youtube\\.com|twitch\\.tv|kick\\.com)(/.*)?$");
        if (looksUrl) {
            URI u;
            try {
                u = new URI(s.matches("(?i)^https?://.*") ? s.replace(" ", "%20") : "https://" + s.replace(" ", "%20"));
            } catch (Exception e) {
                return null;
            }
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            String path = u.getRawPath() == null ? "" : u.getRawPath();
            List<String> parts = new ArrayList<>();
            for (String p : path.split("/")) if (!p.isEmpty()) parts.add(decode(p));
            String first = parts.isEmpty() ? "" : parts.get(0).replaceFirst("^@", "");

            if (host.equals("twitch.tv") || host.endsWith(".twitch.tv")) {
                if (first.isEmpty() || TWITCH_RESERVED.contains(first.toLowerCase(Locale.ROOT))
                        || !TWITCH_LOGIN_RE.matcher(first).matches()) return null;
                return twitch(first);
            }
            if (host.equals("kick.com") || host.endsWith(".kick.com")) {
                if (first.isEmpty() || KICK_RESERVED.contains(first.toLowerCase(Locale.ROOT))
                        || !KICK_SLUG_RE.matcher(first).matches()) return null;
                return kick(first);
            }
            if (host.equals("youtube.com") || host.endsWith(".youtube.com")) {
                for (String p : parts) {
                    if (p.startsWith("@") && HANDLE_RE.matcher(p.substring(1)).matches()) return youtubeHandle(p);
                }
                int ci = parts.indexOf("channel");
                if (ci != -1 && ci + 1 < parts.size() && CHANNEL_ID_RE.matcher(parts.get(ci + 1)).matches()) {
                    return youtubeId(parts.get(ci + 1));
                }
                if (parts.size() >= 2 && (parts.get(0).equals("c") || parts.get(0).equals("user"))) {
                    try {
                        return Channel.resolveLater("https://www.youtube.com/" + parts.get(0) + "/"
                                + URLEncoder.encode(parts.get(1), "UTF-8").replace("+", "%20"));
                    } catch (UnsupportedEncodingException e) {
                        return null;
                    }
                }
            }
            return null;
        }

        String nick = s.replaceFirst("^@", "");
        if (HANDLE_RE.matcher(nick).matches()) return youtubeHandle(nick);
        return null;
    }

    /** Превращает строку в канал; для /c/ и /user/ ходит в сеть. */
    public static Channel resolve(String raw) throws IOException {
        Channel c = normalize(raw);
        if (c == null) throw new IOException("не распознан канал");
        if (c.key != null) return c;
        String html = Http.get(c.resolveUrl, YouTube.headers());
        Matcher m = Pattern.compile("\"(?:externalId|channelId)\":\"(UC[\\w-]{22})\"").matcher(html);
        Matcher canon = Pattern.compile("<link rel=\"canonical\" href=\"https://www\\.youtube\\.com/channel/(UC[\\w-]{22})\"").matcher(html);
        if (canon.find()) return youtubeId(canon.group(1));
        if (m.find()) return youtubeId(m.group(1));
        throw new IOException("не удалось определить channel id");
    }

    /** По строке / пробелу / запятой; всё после # — комментарий. */
    public static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("\\r?\\n")) {
            String l = line.replaceAll("#.*$", "").trim();
            if (l.isEmpty()) continue;
            String[] parts = l.split("[\\s,;]+");
            // строка из нескольких слов: берём только то, что похоже на ссылку/ник,
            // чтобы заголовки и подписи в файле («время стрима») не стали каналами
            for (String part : parts) {
                if (part.isEmpty()) continue;
                if (parts.length == 1 || looksLikeRef(part)) out.add(part);
            }
        }
        return out;
    }

    /** Похоже ли слово на ссылку, @ник, twitch:/kick: или id канала. */
    static boolean looksLikeRef(String t) {
        return t.startsWith("@") || t.contains("/") || t.contains(".")
                || CHANNEL_ID_RE.matcher(t).matches()
                || t.toLowerCase(Locale.ROOT).matches("^(twitch|tw|kick):.+");
    }
}
