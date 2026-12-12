package org.oneforall.eos;

import java.util.HashMap;
import java.util.Map;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

final class SdkGuardTest implements Opcodes {
    private static final String PLATFORM = "gg/sona/eos/EosPlatform";

    static void verify() throws Exception {
        byte[] sdk = fixtureSdk("createPlatform");
        AgentProfile profile = new AgentProfile("product", "sandbox", "deployment", "client", "key", "cache");
        var guarded = new FixtureLoader(SdkGuard.apply(sdk, profile));
        if (run(guarded, "other-product") != null) throw new AssertionError("Foreign EOS platform started");
        if (run(guarded, profile.product()) == null) throw new AssertionError("Approved EOS platform was denied");
        if (run(new FixtureLoader(SdkGuard.apply(sdk, null)), profile.product()) != null) {
            throw new AssertionError("Guard-only EOS platform started");
        }

        var transformer = new StartupAgent.ServicesTransformer(profile);
        byte[] renamed = transformer.transform(null, SdkGuard.TARGET, null, null, fixtureSdk("renamedFactory"));
        ClassLoader renamedLoader = new FixtureLoader(renamed);
        Class<?> sdkClass = renamedLoader.loadClass(SdkGuard.TARGET.replace('/', '.'));
        Class<?> options = renamedLoader.loadClass(SdkGuard.OPTIONS.replace('/', '.'));
        if (sdkClass.getMethod("renamedFactory", options).invoke(sdkClass.getConstructor().newInstance(),
                options.getConstructor(String.class).newInstance(profile.product())) != null) {
            throw new AssertionError("Renamed EOS factory escaped fallback");
        }
        byte[] unsupported = holder(BridgePatch.TARGET);
        if (transformer.transform(null, BridgePatch.TARGET, null, null, unsupported) != null) {
            throw new AssertionError("Unknown PolyPlus bridge should load unchanged");
        }
        byte[] patchedSdk = transformer.transform(null, SdkGuard.TARGET, null, null, sdk);
        if (run(new FixtureLoader(patchedSdk), "other-product") != null) {
            throw new AssertionError("Incompatible bridge can start foreign EOS platform");
        }
    }

    private static Object run(ClassLoader loader, String product) throws Exception {
        Class<?> sdk = loader.loadClass(SdkGuard.TARGET.replace('/', '.'));
        Class<?> options = loader.loadClass(SdkGuard.OPTIONS.replace('/', '.'));
        return sdk.getMethod("createPlatform", options).invoke(sdk.getConstructor().newInstance(),
                options.getConstructor(String.class).newInstance(product));
    }

    private static byte[] fixtureSdk(String methodName) {
        ClassWriter writer = start(SdkGuard.TARGET);
        constructor(writer);
        MethodVisitor out = writer.visitMethod(ACC_PUBLIC, methodName, SdkGuard.FACTORY, null, null);
        out.visitCode();
        out.visitTypeInsn(NEW, PLATFORM);
        out.visitInsn(DUP);
        out.visitMethodInsn(INVOKESPECIAL, PLATFORM, "<init>", "()V", false);
        out.visitInsn(ARETURN);
        out.visitMaxs(0, 0);
        out.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static ClassWriter start(String name) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(V21, ACC_PUBLIC, name, null, "java/lang/Object", null);
        return writer;
    }

    private static void constructor(ClassWriter writer) {
        MethodVisitor out = writer.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        out.visitCode();
        out.visitVarInsn(ALOAD, 0);
        out.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        out.visitInsn(RETURN);
        out.visitMaxs(0, 0);
        out.visitEnd();
    }

    private static byte[] holder(String name) {
        ClassWriter writer = start(name);
        constructor(writer);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] fixtureOptions() {
        String name = SdkGuard.OPTIONS;
        ClassWriter writer = start(name);
        writer.visitField(ACC_PRIVATE, "product", "Ljava/lang/String;", null, null).visitEnd();
        MethodVisitor out = writer.visitMethod(ACC_PUBLIC, "<init>", "(Ljava/lang/String;)V", null, null);
        out.visitCode();
        out.visitVarInsn(ALOAD, 0);
        out.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        out.visitVarInsn(ALOAD, 0);
        out.visitVarInsn(ALOAD, 1);
        out.visitFieldInsn(PUTFIELD, name, "product", "Ljava/lang/String;");
        out.visitInsn(RETURN);
        out.visitMaxs(0, 0);
        out.visitEnd();
        for (String getter : new String[]{"getProductId", "getSandboxId", "getDeploymentId"}) {
            out = writer.visitMethod(ACC_PUBLIC, getter, "()Ljava/lang/String;", null, null);
            out.visitCode();
            switch (getter) {
                case "getProductId" -> {
                    out.visitVarInsn(ALOAD, 0);
                    out.visitFieldInsn(GETFIELD, name, "product", "Ljava/lang/String;");
                }
                case "getSandboxId" -> out.visitLdcInsn("sandbox");
                default -> out.visitLdcInsn("deployment");
            }
            out.visitInsn(ARETURN);
            out.visitMaxs(0, 0);
            out.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static final class FixtureLoader extends ClassLoader {
        private final Map<String, byte[]> fixtures = new HashMap<>();

        FixtureLoader(byte[] sdk) {
            fixtures.put(SdkGuard.TARGET.replace('/', '.'), sdk);
            fixtures.put(SdkGuard.OPTIONS.replace('/', '.'), fixtureOptions());
            fixtures.put(PLATFORM.replace('/', '.'), holder(PLATFORM));
        }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = fixtures.get(name);
            if (bytes == null) throw new ClassNotFoundException(name);
            return defineClass(name, bytes, 0, bytes.length);
        }
    }
}
