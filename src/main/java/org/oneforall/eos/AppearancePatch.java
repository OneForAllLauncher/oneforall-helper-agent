package org.oneforall.eos;

import org.objectweb.asm.*;

import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.util.jar.JarFile;

final class AppearancePatch {
    static final String CATALOG = "org/polyfrost/polyplus/client/cosmetics/CosmeticCatalog";
    static final String SYNC = "org/polyfrost/polyplus/client/cosmetics/CosmeticSync";
    static final String PLAYER_INFO = "net/minecraft/client/multiplayer/PlayerInfo";
    static final String CONNECTION = "net/minecraft/client/multiplayer/ClientPacketListener";
    static final String LEGACY_INFO = "net/minecraft/unmapped/C_97147141";
    static final String LEGACY_CONNECTION = "net/minecraft/unmapped/C_88014908";
    private static final String LEGACY_PACKET = "net/minecraft/unmapped/C_70759607";
    private static final String REMOVE_PACKET = "net/minecraft/network/protocol/game/ClientboundPlayerInfoRemovePacket";
    private static final String HELPER = "org/oneforall/eos/OfflineAppearance";
    private static final String PROFILE = "Lcom/mojang/authlib/GameProfile;";
    private static final String UUID = "Ljava/util/UUID;";
    private static final String STRING = "Ljava/lang/String;";
    private static final String SUPPLIER = "Ljava/util/function/Supplier;";
    private static final String SKIN = "(" + PROFILE + ")" + SUPPLIER;
    private static final Handle LAMBDA = new Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory",
        "metafactory", "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;", false);

    private AppearancePatch() {}

    static Class<?> installRuntime(Instrumentation instrumentation) throws Exception {
        // Knot isolates agent JARs from mods. Expose only the appearance helper and its parser to the bootstrap loader.
        var runtime = Files.createTempFile("oneforall-appearance-", ".jar");
        runtime.toFile().deleteOnExit();
        try (var input = AppearancePatch.class.getResourceAsStream("/oneforall-appearance-runtime.jar");
             var output = Files.newOutputStream(runtime)) {
            if (input == null) throw new java.io.IOException("Missing offline appearance runtime");
            input.transferTo(output);
        }
        // The JVM retains the appended JAR for class loading.
        instrumentation.appendToBootstrapClassLoaderSearch(new JarFile(runtime.toFile()));
        return Class.forName(HELPER.replace('/', '.'), false, null);
    }

    static boolean targets(String name) {
        return CATALOG.equals(name) || SYNC.equals(name) || PLAYER_INFO.equals(name) || CONNECTION.equals(name)
            || LEGACY_INFO.equals(name) || LEGACY_CONNECTION.equals(name);
    }

    static byte[] apply(String target, byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        int expected = switch (target) {
            case CATALOG -> 1;
            case PLAYER_INFO, CONNECTION, LEGACY_CONNECTION -> 2;
            case LEGACY_INFO -> 4;
            case SYNC -> 3;
            default -> throw new IllegalArgumentException("Unexpected offline appearance class");
        };
        String refresh = target.equals(SYNC) ? refreshMethod(reader) : null;
        int[] matched = {0};
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                       String signature, String[] exceptions) {
                MethodVisitor output = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (target.equals(CATALOG) && name.startsWith("accountId$")
                        && descriptor.equals("(" + UUID + ")" + UUID)) {
                    matched[0]++;
                    return beforeReturn(output, Opcodes.ARETURN, mv -> call(mv, "accountId", "(" + UUID + ")" + UUID));
                }
                if (target.equals(SYNC)) {
                    if (name.equals("normalizePlayerUuid") && descriptor.equals("(" + STRING + ")" + STRING)) {
                        matched[0]++;
                        return atStart(output, mv -> replaceArgument(mv, "subscriptionId", STRING));
                    }
                    if (name.equals("findPlayer") && descriptor.startsWith("(" + UUID + ")L")) {
                        matched[0]++;
                        return atStart(output, mv -> replaceArgument(mv, "entityId", UUID));
                    }
                    if (name.equals("reconcileVisiblePlayers") && descriptor.equals("()V")) {
                        return new MethodVisitor(Opcodes.ASM9, output) {
                            @Override public void visitCode() {
                                super.visitCode();
                                mv.visitVarInsn(Opcodes.ALOAD, 0);
                                mv.visitInvokeDynamicInsn("run", "(L" + SYNC + ";)Ljava/lang/Runnable;", LAMBDA,
                                    Type.getMethodType("()V"),
                                    new Handle(Opcodes.H_INVOKEVIRTUAL, SYNC, refresh, "()Ljava/lang/Object;", false),
                                    Type.getMethodType("()V"));
                                call(mv, "refreshIfChanged", "(Ljava/lang/Runnable;)V");
                            }

                            @Override public void visitMethodInsn(int opcode, String owner, String method,
                                                                  String type, boolean isInterface) {
                                if (owner.equals(SYNC) && method.equals("isRealPlayer") && type.equals("(" + UUID + ")Z")) {
                                    matched[0]++;
                                    call(mv, "accountId", "(" + UUID + ")" + UUID);
                                }
                                super.visitMethodInsn(opcode, owner, method, type, isInterface);
                            }
                        };
                    }
                }
                if (target.equals(LEGACY_INFO)) {
                    if (name.equals("<init>") && (descriptor.equals("(" + PROFILE + ")V")
                            || descriptor.equals("(L" + LEGACY_PACKET + "$C_05019996;)V"))) {
                        matched[0]++;
                        return beforeReturn(output, Opcodes.RETURN, mv -> {
                            mv.visitVarInsn(Opcodes.ALOAD, 0);
                            mv.visitFieldInsn(Opcodes.GETFIELD, LEGACY_INFO, "f_11218464", PROFILE);
                            call(mv, "observeLegacy", "(Ljava/lang/Object;)V");
                        });
                    }
                    if (name.equals("m_43711914") && descriptor.equals("()V")) {
                        matched[0]++;
                        return new MethodVisitor(Opcodes.ASM9, output) {
                            @Override public void visitCode() {
                                super.visitCode();
                                Label ready = new Label();
                                mv.visitVarInsn(Opcodes.ALOAD, 0);
                                mv.visitFieldInsn(Opcodes.GETFIELD, LEGACY_INFO, "f_11218464", PROFILE);
                                call(mv, "legacyPending", "(Ljava/lang/Object;)Z");
                                mv.visitJumpInsn(Opcodes.IFEQ, ready);
                                mv.visitInsn(Opcodes.RETURN);
                                mv.visitLabel(ready);
                                mv.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                            }

                            @Override public void visitFieldInsn(int opcode, String owner, String field, String type) {
                                super.visitFieldInsn(opcode, owner, field, type);
                                if (opcode == Opcodes.GETFIELD && owner.equals(LEGACY_INFO)
                                        && field.equals("f_11218464") && type.equals(PROFILE)) {
                                    matched[0]++;
                                    call(mv, "legacySkinProfile", "(Ljava/lang/Object;)Ljava/lang/Object;");
                                    mv.visitTypeInsn(Opcodes.CHECKCAST, "com/mojang/authlib/GameProfile");
                                }
                            }
                        };
                    }
                }
                if (target.equals(LEGACY_CONNECTION)) {
                    if (name.equals("m_13942618") && descriptor.equals("(Lnet/minecraft/unmapped/C_95231345;)V")) {
                        matched[0]++;
                        return atStart(output, mv -> call(mv, "clear", "()V"));
                    }
                    if (name.equals("m_67550445") && descriptor.equals("(L" + LEGACY_PACKET + ";)V")) {
                        return new MethodVisitor(Opcodes.ASM9, output) {
                            @Override public void visitMethodInsn(int opcode, String owner, String method,
                                                                  String type, boolean isInterface) {
                                if (owner.equals("java/util/Map") && method.equals("remove")
                                        && type.equals("(Ljava/lang/Object;)Ljava/lang/Object;")) {
                                    matched[0]++;
                                    mv.visitInsn(Opcodes.DUP);
                                    call(mv, "forgetLegacy", "(Ljava/lang/Object;)V");
                                }
                                super.visitMethodInsn(opcode, owner, method, type, isInterface);
                            }
                        };
                    }
                }
                if (target.equals(PLAYER_INFO)) {
                    if (name.equals("<init>") && descriptor.equals("(" + PROFILE + "Z)V")) {
                        matched[0]++;
                        return beforeReturn(output, Opcodes.RETURN, mv -> {
                            mv.visitVarInsn(Opcodes.ALOAD, 1);
                            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "com/mojang/authlib/GameProfile", "id", "()" + UUID, false);
                            mv.visitVarInsn(Opcodes.ALOAD, 1);
                            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "com/mojang/authlib/GameProfile", "name", "()" + STRING, false);
                            call(mv, "observe", "(" + UUID + STRING + ")V");
                        });
                    }
                    if (name.equals("createSkinLookup") && descriptor.equals(SKIN)) {
                        matched[0]++;
                        return beforeReturn(output, Opcodes.ARETURN, mv -> {
                            mv.visitVarInsn(Opcodes.ALOAD, 0);
                            mv.visitInvokeDynamicInsn("apply", "()Ljava/util/function/Function;", LAMBDA,
                                Type.getMethodType("(Ljava/lang/Object;)Ljava/lang/Object;"),
                                new Handle(Opcodes.H_INVOKESTATIC, PLAYER_INFO, name, SKIN, false),
                                Type.getMethodType(SKIN));
                            call(mv, "wrapSkin", "(" + SUPPLIER + "Ljava/lang/Object;Ljava/util/function/Function;)" + SUPPLIER);
                        });
                    }
                }
                if (target.equals(CONNECTION)) {
                    if (name.equals("close") && descriptor.equals("()V")) {
                        matched[0]++;
                        return beforeReturn(output, Opcodes.RETURN, mv -> call(mv, "clear", "()V"));
                    }
                    if (name.equals("handlePlayerInfoRemove") && descriptor.equals("(L" + REMOVE_PACKET + ";)V")) {
                        matched[0]++;
                        return beforeReturn(output, Opcodes.RETURN, mv -> {
                            mv.visitVarInsn(Opcodes.ALOAD, 1);
                            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, REMOVE_PACKET, "profileIds", "()Ljava/util/List;", false);
                            call(mv, "forget", "(Ljava/util/List;)V");
                        });
                    }
                }
                return output;
            }
        }, 0);
        if (matched[0] != expected) throw new IllegalArgumentException("Unexpected offline appearance hook count");
        return writer.toByteArray();
    }

    private static String refreshMethod(ClassReader reader) {
        var methods = new java.util.ArrayList<String>();
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                       String signature, String[] exceptions) {
                if ((access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC)) == Opcodes.ACC_PUBLIC
                        && name.startsWith("refreshVisibleSubscriptions-")
                        && descriptor.equals("()Ljava/lang/Object;")) methods.add(name);
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        if (methods.size() != 1) throw new IllegalArgumentException("Missing PolyPlus subscription refresh");
        return methods.getFirst();
    }

    private static MethodVisitor atStart(MethodVisitor output, java.util.function.Consumer<MethodVisitor> inject) {
        return new MethodVisitor(Opcodes.ASM9, output) {
            @Override public void visitCode() {
                super.visitCode();
                inject.accept(mv);
            }
        };
    }

    private static MethodVisitor beforeReturn(MethodVisitor output, int expected,
                                               java.util.function.Consumer<MethodVisitor> inject) {
        return new MethodVisitor(Opcodes.ASM9, output) {
            @Override public void visitInsn(int opcode) {
                if (opcode == expected) inject.accept(mv);
                super.visitInsn(opcode);
            }
        };
    }

    private static void replaceArgument(MethodVisitor mv, String method, String type) {
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        call(mv, method, "(" + type + ")" + type);
        mv.visitVarInsn(Opcodes.ASTORE, 1);
    }

    private static void call(MethodVisitor mv, String method, String descriptor) {
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, HELPER, method, descriptor, false);
    }
}
