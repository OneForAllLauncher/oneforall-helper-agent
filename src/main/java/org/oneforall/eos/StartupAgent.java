package org.oneforall.eos;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;

public final class StartupAgent {
    public static void premain(String argument, Instrumentation instrumentation) {
        try {
            for (Class<?> loaded : instrumentation.getAllLoadedClasses()) {
                String name = loaded.getName().replace('.', '/');
                if (RealmsGuard.requiresGameCheck(name) || BridgePatch.TARGET.equals(name)
                        || SdkGuard.TARGET.equals(name) || OidcGate.TARGET.equals(name)) {
                    throw new IllegalStateException("Service class already defined");
                }
            }

            Properties values = new Properties();
            try (var input = StartupAgent.class.getResourceAsStream(AgentProfile.RESOURCE)) {
                if (input == null) throw new IllegalStateException("Missing embedded configuration");
                values.load(input);
            }
            AgentProfile profile = null;
            boolean forcedGuard = "guard".equals(argument);
            if (argument != null && !argument.isEmpty() && !forcedGuard) {
                throw new IllegalArgumentException("Unrecognized agent option");
            }
            String configuredApi = AgentProfile.configuredApi(values);
            String requestedApi = System.getProperty("polyplus.apiUrl", configuredApi);
            System.setProperty("polyplus.apiUrl", selectApi(configuredApi, requestedApi, forcedGuard));
            if (!forcedGuard && values.containsKey("productId")) {
                try {
                    profile = AgentProfile.load(values, Path.of("."), System.getProperty("oneforall.accountId"));
                } catch (Exception invalidProfile) {
                    System.err.println("OneForAll EOS is unavailable: embedded game settings or local cache are invalid.");
                }
            }
            System.clearProperty(OidcGate.VERIFIED);
            instrumentation.addTransformer(new ServicesTransformer(profile));
        } catch (Exception exception) {
            System.err.println("OneForAll could not establish the protected client session. Check the Plus endpoint and agent arguments.");
            System.exit(2);
        }
    }

    static String selectApi(String configuredApi, String requestedApi, boolean forcedGuard) {
        var requested = AgentProfile.apiUri(requestedApi);
        if (!forcedGuard && !AgentProfile.apiUri(configuredApi).equals(requested)) {
            throw new IllegalArgumentException("Different Plus backend");
        }
        return requested.toASCIIString();
    }

    static final class ServicesTransformer implements ClassFileTransformer {
        private final AgentProfile profile;
        private final AtomicBoolean warned = new AtomicBoolean();

        ServicesTransformer(AgentProfile profile) {
            this.profile = profile;
        }

        @Override public byte[] transform(ClassLoader loader, String name, Class<?> redef,
                                         ProtectionDomain domain, byte[] bytes) {
            if (RealmsGuard.requiresGameCheck(name)) {
                try {
                    if (RealmsGuard.isRealmsClass(name)) return RealmsGuard.applyVerified(loader, bytes);
                    RealmsGuard.verifyGame(loader);
                } catch (Exception | LinkageError incompatible) {
                    System.err.println("OneForAll could not verify Minecraft's Realms guard for "
                            + name + ": " + incompatible.getMessage());
                    // A transformer exception alone leaves the original class active.
                    return new byte[]{0};
                }
            }
            if (OidcGate.TARGET.equals(name)) {
                try {
                    return OidcGate.apply(bytes);
                } catch (RuntimeException | LinkageError incompatible) {
                    noteFallback();
                }
            }
            if (SdkGuard.TARGET.equals(name)) {
                try {
                    return SdkGuard.apply(bytes, profile);
                } catch (RuntimeException | LinkageError incompatible) {
                    noteFallback();
                    // Stub every recognized platform factory on an unexpected SDK.
                    return SdkGuard.disableFactories(bytes);
                }
            }
            if (BridgePatch.TARGET.equals(name)) {
                if (profile != null) {
                    try {
                        return BridgePatch.apply(bytes, profile);
                    } catch (RuntimeException | LinkageError incompatible) {
                        noteFallback();
                    }
                } else {
                    noteFallback();
                }
                try {
                    return RealmsGuard.disableEos(bytes);
                } catch (RuntimeException | LinkageError incompatible) {
                    // The independent SDK gate prevents a platform using different deployment options.
                    return null;
                }
            }
            return null;
        }

        private void noteFallback() {
            if (warned.compareAndSet(false, true)) {
                System.err.println("OneForAll EOS is unavailable for this launch. Minecraft will continue.");
            }
        }
    }
}
