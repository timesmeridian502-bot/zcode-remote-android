package com.zcode.remote.shell;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class RemoteLink {
    private static final Pattern URL = Pattern.compile("https://[^\\s\"'<>]+", Pattern.CASE_INSENSITIVE);

    private RemoteLink() { }

    // Check the destination and device identifier, not the site's authentication state.
    static boolean isValid(String value) {
        if (value == null) return false;
        try {
            URI uri = new URI(value.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || !"zcode.z.ai".equalsIgnoreCase(uri.getHost())
                    || uri.getRawUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)) return false;

            String path = uri.getRawPath();
            if (!"/remote/v4".equals(path) && !"/remote/v4/".equals(path)
                    && !"/remote/v3".equals(path) && !"/remote/v3/".equals(path)) return false;

            String query = uri.getRawQuery();
            if (query == null) return false;
            int count = 0;
            for (String part : query.split("&")) {
                int split = part.indexOf('=');
                String key = split < 0 ? part : part.substring(0, split);
                if ("sid".equals(URLDecoder.decode(key, StandardCharsets.UTF_8.name()))) {
                    if (split < 0 || URLDecoder.decode(part.substring(split + 1),
                            StandardCharsets.UTF_8.name()).trim().isEmpty()) return false;
                    count++;
                }
            }
            return count == 1;
        } catch (Exception e) {
            return false;
        }
    }

    static String fromText(String text) {
        if (text == null) return null;
        String value = text.trim();
        if (isValid(value)) return value;
        Matcher matcher = URL.matcher(value);
        while (matcher.find()) {
            if (isValid(matcher.group())) return matcher.group();
        }
        return null;
    }
}
