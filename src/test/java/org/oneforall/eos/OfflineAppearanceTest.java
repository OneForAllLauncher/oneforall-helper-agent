package org.oneforall.eos;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;
import java.util.UUID;
import java.util.jar.JarFile;

final class OfflineAppearanceTest {
    private OfflineAppearanceTest() {}

    static void verify() throws Exception {
        String name = "AliasFixture";
        UUID offline = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        UUID account = UUID.randomUUID();
        if (!OfflineAppearance.matchesOfflineId(offline, name)
                || OfflineAppearance.matchesOfflineId(offline, "aliasfixture")
                || OfflineAppearance.matchesOfflineId(account, name)
                || !OfflineAppearance.accountId(offline).equals(offline)) {
            throw new AssertionError("Accepted an invalid or unobserved offline alias");
        }
        var keyPair = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        String canonical = compact(account);
        JsonObject alias = profile(compact(offline), canonical, name, keyPair.getPrivate());
        var resolved = OfflineAppearance.verifiedProfile(alias, compact(offline), name, null, keyPair.getPublic());
        if (resolved == null || !resolved.account().equals(account)) {
            throw new AssertionError("Lost the canonical ID of the signed Drasl alias");
        }
        JsonObject byName = profile(canonical, canonical, name, keyPair.getPrivate());
        if (OfflineAppearance.verifiedProfile(byName, canonical, name, canonical, keyPair.getPublic()) == null) {
            throw new AssertionError("Rejected signed profile loaded by canonical ID");
        }
        if (OfflineAppearance.verifiedProfile(alias, compact(offline), name, compact(UUID.randomUUID()),
                keyPair.getPublic()) != null
                || OfflineAppearance.verifiedProfile(alias, compact(offline), "Other", null,
                keyPair.getPublic()) != null
                || OfflineAppearance.verifiedProfile(alias, compact(offline), name, null,
                KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic()) != null) {
            throw new AssertionError("Accepted a mismatched profile or signature");
        }
    }

    static void verifyHooks(Path polyplus, Path minecraft) throws Exception {
        try (JarFile plus = new JarFile(polyplus.toFile()); JarFile game = new JarFile(minecraft.toFile())) {
            checkHook(plus, AppearancePatch.CATALOG);
            checkHook(plus, AppearancePatch.SYNC);
            if (game.getJarEntry(AppearancePatch.LEGACY_INFO + ".class") != null) {
                checkHook(game, AppearancePatch.LEGACY_INFO);
                checkHook(game, AppearancePatch.LEGACY_CONNECTION);
            } else {
                checkHook(game, AppearancePatch.PLAYER_INFO);
                checkHook(game, AppearancePatch.CONNECTION);
            }
        }
    }

    private static void checkHook(JarFile jar, String target) throws Exception {
        try (var in = jar.getInputStream(jar.getJarEntry(target + ".class"))) {
            byte[] bytes = AppearancePatch.apply(target, in.readAllBytes());
            if (!new org.objectweb.asm.ClassReader(bytes).getClassName().equals(target)) {
                throw new AssertionError("Unexpected class after patching " + target);
            }
        }
    }

    private static String compact(UUID uuid) {
        return uuid.toString().replace("-", "");
    }

    private static JsonObject profile(String responseId, String account, String name, PrivateKey key) throws Exception {
        String payload = """
            {"profileId":"%s","profileName":"%s","textures":{}}
            """.formatted(account, name);
        String textures = Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        Signature signer = Signature.getInstance("SHA1withRSA");
        signer.initSign(key);
        signer.update(textures.getBytes(StandardCharsets.US_ASCII));
        String signature = Base64.getEncoder().encodeToString(signer.sign());
        return JsonParser.parseString("""
            {"id":"%s","name":"%s","properties":[{"name":"textures","value":"%s","signature":"%s"}]}
            """.formatted(responseId, name, textures, signature)).getAsJsonObject();
    }
}
