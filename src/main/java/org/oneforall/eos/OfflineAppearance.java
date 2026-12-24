package org.oneforall.eos;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import javax.net.ssl.HttpsURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Resolves public appearance data for observed offline profiles. Game profiles used for login stay intact. */
public final class OfflineAppearance {
    private static final URI DRASL = URI.create("https://oneforall.tailbdaf19.ts.net:8443/authlib-injector/");
    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_]{1,16}");
    private static final Pattern PROFILE_ID = Pattern.compile("[a-fA-F0-9]{32}");
    private static final int MAX_PLAYERS = 1024;
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final ThreadPoolExecutor LOOKUPS = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(128), task -> Thread.ofVirtual().name("OneForAll appearance lookup").unstarted(task));
    private static final ConcurrentHashMap<UUID, Entry> PLAYERS = new ConcurrentHashMap<>();
    private static final AtomicBoolean CHANGED = new AtomicBoolean();
    private static volatile PublicKey textureKey;

    private OfflineAppearance() {}

    private static final class Entry {
        volatile Resolved resolved;
        volatile boolean completed;
    }

    record Resolved(UUID account, String name, String textures, String signature) {}

    public static void observe(UUID id, String name) {
        if (!matchesOfflineId(id, name) || PLAYERS.containsKey(id) || PLAYERS.size() >= MAX_PLAYERS) return;
        Entry entry = new Entry();
        if (PLAYERS.putIfAbsent(id, entry) != null) return;
        try {
            LOOKUPS.execute(() -> {
                if (PLAYERS.get(id) != entry) return;
                try {
                    entry.resolved = resolve(id, name);
                    if (entry.resolved != null && PLAYERS.get(id) == entry) CHANGED.set(true);
                } catch (IOException | GeneralSecurityException | RuntimeException ignored) {
                    // Keep vanilla appearance on a missing, invalid or unreachable profile.
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    entry.completed = true;
                }
            });
        } catch (RejectedExecutionException busy) {
            PLAYERS.remove(id, entry);
        }
    }

    static boolean matchesOfflineId(UUID id, String name) {
        return id.version() == 3 && NAME.matcher(name).matches()
            && id.equals(UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)));
    }

    public static UUID accountId(UUID id) {
        Entry entry = id.version() == 3 ? PLAYERS.get(id) : null;
        Resolved resolved = entry == null ? null : entry.resolved;
        return resolved == null ? id : resolved.account();
    }

    public static String subscriptionId(String id) {
        try {
            return accountId(UUID.fromString(id)).toString();
        } catch (IllegalArgumentException invalid) {
            return id;
        }
    }

    public static UUID entityId(UUID account) {
        if (account.version() != 4) return account;
        for (var player : PLAYERS.entrySet()) {
            Resolved resolved = player.getValue().resolved;
            if (resolved != null && account.equals(resolved.account())) return player.getKey();
        }
        return account;
    }

    public static void forget(List<UUID> departed) {
        for (UUID id : departed) {
            Entry entry = PLAYERS.remove(id);
            if (entry != null && entry.resolved != null) CHANGED.set(true);
        }
    }

    public static void clear() {
        PLAYERS.clear();
        LOOKUPS.getQueue().clear();
        CHANGED.set(false);
    }

    public static void refreshIfChanged(Runnable refresh) {
        if (CHANGED.getAndSet(false)) refresh.run();
    }

    private static Resolved resolve(UUID observed, String name)
            throws IOException, InterruptedException, GeneralSecurityException {
        String offline = observed.toString().replace("-", "");
        JsonObject profile = fetch("sessionserver/session/minecraft/profile/" + offline + "?unsigned=false");
        if (profile != null) {
            return verifiedProfile(profile, offline, name, null, textureKey());
        }

        // Stock Drasl can leave OfflineSkins disabled. Resolve the same exact name through its account API.
        JsonObject identity = fetch("api/users/profiles/minecraft/" + name);
        if (identity == null || !name.equals(identity.get("name").getAsString())) return null;
        String canonical = identity.get("id").getAsString();
        if (!PROFILE_ID.matcher(canonical).matches()) return null;
        profile = fetch("sessionserver/session/minecraft/profile/" + canonical + "?unsigned=false");
        return profile == null ? null : verifiedProfile(profile, canonical, name, canonical, textureKey());
    }

    static Resolved verifiedProfile(JsonObject profile, String queriedId, String name, String expectedAccount,
                                    PublicKey key) throws GeneralSecurityException {
        if (!name.equals(profile.get("name").getAsString())
                || !queriedId.equalsIgnoreCase(profile.get("id").getAsString())) return null;
        for (var item : profile.getAsJsonArray("properties")) {
            JsonObject property = item.getAsJsonObject();
            if (!"textures".equals(property.get("name").getAsString()) || !property.has("signature")) continue;
            String value = property.get("value").getAsString();
            String signature = property.get("signature").getAsString();
            Signature verifier = Signature.getInstance("SHA1withRSA"); // Yggdrasil profile-property format.
            verifier.initVerify(key);
            verifier.update(value.getBytes(StandardCharsets.US_ASCII));
            if (!verifier.verify(Base64.getDecoder().decode(signature))) return null;
            JsonObject payload = JsonParser.parseString(new String(Base64.getDecoder().decode(value),
                StandardCharsets.UTF_8)).getAsJsonObject();
            String account = payload.get("profileId").getAsString();
            if (!PROFILE_ID.matcher(account).matches() || !name.equals(payload.get("profileName").getAsString())
                    || (expectedAccount != null && !expectedAccount.equalsIgnoreCase(account))) return null;
            UUID canonical = UUID.fromString(account.replaceFirst(
                "(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
            if (canonical.version() != 4) return null;
            return new Resolved(canonical, name, value, signature);
        }
        return null;
    }

    private static PublicKey textureKey() throws IOException, InterruptedException, GeneralSecurityException {
        PublicKey key = textureKey;
        if (key != null) return key;
        JsonObject metadata = fetch("");
        if (metadata == null) throw new IOException("Missing Drasl metadata");
        String pem = metadata.get("signaturePublickey").getAsString();
        byte[] encoded = Base64.getMimeDecoder().decode(
            pem.replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", ""));
        key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encoded));
        textureKey = key;
        return key;
    }

    private static JsonObject fetch(String path) throws IOException, InterruptedException {
        var connection = (HttpsURLConnection) DRASL.resolve(path).toURL().openConnection();
        connection.setConnectTimeout(4_000);
        connection.setReadTimeout(4_000);
        connection.setInstanceFollowRedirects(false);
        try {
            int status = connection.getResponseCode();
            if (status == 204 || status == 404) return null;
            if (status != 200) throw new IOException("Unexpected Drasl profile response");
            try (var body = connection.getInputStream()) {
                byte[] bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) throw new IOException("Oversized Drasl profile");
                return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            }
        } finally {
            connection.disconnect();
        }
    }

    public static void observeLegacy(Object profile) {
        try {
            var type = profile.getClass();
            UUID id = (UUID) type.getMethod("getId").invoke(profile);
            String name = (String) type.getMethod("getName").invoke(profile);
            if (id != null && name != null) observe(id, name);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            // Leave vanilla appearance active when the profile API differs.
        }
    }

    public static void forgetLegacy(Object id) {
        if (id instanceof UUID uuid) forget(List.of(uuid));
    }

    private static Entry legacyEntry(Object profile) throws ReflectiveOperationException {
        var type = profile.getClass();
        UUID id = (UUID) type.getMethod("getId").invoke(profile);
        Entry entry = id == null ? null : PLAYERS.get(id);
        if (entry == null) return null;
        Object properties = type.getMethod("getProperties").invoke(profile);
        return Boolean.TRUE.equals(properties.getClass().getMethod("containsKey", Object.class)
            .invoke(properties, "textures")) ? null : entry;
    }

    public static boolean legacyPending(Object profile) {
        try {
            Entry entry = legacyEntry(profile);
            return entry != null && !entry.completed;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    public static Object legacySkinProfile(Object profile) {
        try {
            Entry entry = legacyEntry(profile);
            Resolved resolved = entry == null ? null : entry.resolved;
            if (resolved == null) return profile;
            var type = profile.getClass();
            Object copy = type.getConstructor(UUID.class, String.class)
                .newInstance(resolved.account(), resolved.name());
            Object properties = type.getMethod("getProperties").invoke(copy);
            Class<?> property = type.getClassLoader().loadClass("com.mojang.authlib.properties.Property");
            Object texture = property.getConstructor(String.class, String.class, String.class)
                .newInstance("textures", resolved.textures(), resolved.signature());
            properties.getClass().getMethod("put", Object.class, Object.class)
                .invoke(properties, "textures", texture);
            return copy;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return profile;
        }
    }

    /** Give the vanilla skin loader a separate, signed profile for appearance only. */
    public static Supplier<?> wrapSkin(Supplier<?> original, Object profile, Function<Object, Supplier<?>> load) {
        try {
            var type = profile.getClass();
            UUID id = (UUID) type.getMethod("id").invoke(profile);
            Entry entry = id.version() == 3 ? PLAYERS.get(id) : null;
            if (entry == null) return original;
            Object properties = type.getMethod("properties").invoke(profile);
            if (Boolean.TRUE.equals(properties.getClass().getMethod("containsKey", Object.class)
                    .invoke(properties, "textures"))) return original;
            return new Supplier<Object>() {
                private Supplier<?> replacement;

                @Override public Object get() {
                    Resolved resolved = entry.resolved;
                    if (resolved == null || PLAYERS.get(id) != entry) return original.get();
                    if (replacement == null) {
                        try {
                            replacement = load.apply(textureProfile(type, resolved));
                        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                            replacement = original;
                        }
                    }
                    return replacement.get();
                }
            };
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return original;
        }
    }

    private static Object textureProfile(Class<?> profile, Resolved resolved) throws ReflectiveOperationException {
        ClassLoader loader = profile.getClassLoader();
        Class<?> multimap = loader.loadClass("com.google.common.collect.Multimap");
        Object values = loader.loadClass("com.google.common.collect.ArrayListMultimap").getMethod("create").invoke(null);
        Class<?> property = loader.loadClass("com.mojang.authlib.properties.Property");
        Object texture = property.getConstructor(String.class, String.class, String.class)
            .newInstance("textures", resolved.textures(), resolved.signature());
        multimap.getMethod("put", Object.class, Object.class).invoke(values, "textures", texture);
        Class<?> propertyMap = loader.loadClass("com.mojang.authlib.properties.PropertyMap");
        Object properties = propertyMap.getConstructor(multimap).newInstance(values);
        return profile.getConstructor(UUID.class, String.class, propertyMap)
            .newInstance(resolved.account(), resolved.name(), properties);
    }
}
