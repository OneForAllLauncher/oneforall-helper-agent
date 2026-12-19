package org.oneforall.eos;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

/** Credential-free preflight used by the launcher for unobfuscated clients. */
public final class GuardProbe {
    public static void main(String[] args) {
        if (args.length != 1) System.exit(2);
        try (var loader = new URLClassLoader(new URL[]{Path.of(args[0]).toUri().toURL()}, null)) {
            var shape = RealmsGuard.verifyGame(loader);
            if (!RealmsGuard.TARGET.equals(shape.target())) System.exit(2);
            try (var input = loader.getResourceAsStream(shape.target() + ".class")) {
                if (input == null) System.exit(2);
                RealmsGuard.applyVerified(loader, input.readAllBytes());
            }
        } catch (Exception | LinkageError incompatible) {
            System.err.println("OneForAll could not verify the Realms request boundary.");
            System.exit(2);
        }
    }
}
