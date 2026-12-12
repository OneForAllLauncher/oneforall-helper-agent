package org.oneforall.eos;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

record AgentProfile(String product, String sandbox, String deployment, String client, String key, String cache) {
    static final String RESOURCE = "/oneforall-eos-public-client.properties";

    static String configuredApi(Properties values) {
        return apiUri(values.getProperty("apiUrl", "")).toASCIIString();
    }

    static AgentProfile load(Properties values, Path instance, String accountId) throws Exception {
        String api = configuredApi(values);
        String product = field(values, "productId");
        String sandbox = field(values, "sandboxId");
        String deployment = field(values, "deploymentId");
        if (!Set.of(product, sandbox, deployment).stream().allMatch(value -> value.matches("[a-fA-F0-9]{32}"))) {
            throw new IOException("Invalid EOS deployment");
        }
        String client = field(values, "clientId");
        String key = field(values, "clientSecret");
        String player = accountId == null
                ? UUID.randomUUID().toString() : UUID.fromString(accountId).toString();
        String namespace = String.join("\n", api, product, sandbox, deployment, client, player);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(namespace.getBytes(StandardCharsets.UTF_8)));
        Path cache = cacheDirectory(instance, hash);
        return new AgentProfile(product, sandbox, deployment, client, key, cache.toString());
    }

    private static Path cacheDirectory(Path instance, String hash) throws IOException {
        Path root = instance.toRealPath();
        for (String part : new String[]{".oneforall-eos", "cache", hash}) {
            Path next = root.resolve(part);
            try {
                Files.createDirectory(next);
            } catch (java.nio.file.FileAlreadyExistsException existing) {
                if (!Files.isDirectory(next, java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw existing;
            }
            root = next;
        }
        return root;
    }

    private static String field(Properties values, String name) throws IOException {
        String value = values.getProperty(name, "");
        if (value.isBlank() || value.length() > 4096 || value.chars().anyMatch(Character::isISOControl)) {
            throw new IOException("Invalid public EOS configuration");
        }
        return value;
    }

    static URI apiUri(String value) {
        URI uri = URI.create(value.replaceFirst("/+$", ""));
        boolean local = Set.of("127.0.0.1", "[::1]", "localhost").contains(String.valueOf(uri.getHost()));
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || local && "http".equals(uri.getScheme()))) {
            throw new IllegalArgumentException("Invalid API origin");
        }
        return uri;
    }
}
