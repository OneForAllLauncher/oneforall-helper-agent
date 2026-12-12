package org.oneforall.eos;

import org.objectweb.asm.*;

// Validate both platform-creation branches before applying the transform.
final class BridgePatch {
    static final String TARGET = "org/polyfrost/polyplus/client/network/eos/EosSdkBridge";
    private static final String OPTIONS = "gg/sona/eos/EosPlatformOptions";
    private static final String CREDENTIALS = "gg/sona/eos/EosClientCredentials";

    static byte[] apply(byte[] bytes, AgentProfile profile) {
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        int[] count = {0};
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                        String signature, String[] exceptions) {
                MethodVisitor output = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (!name.equals("start") || !descriptor.equals("()V")) return output;
                return new MethodVisitor(Opcodes.ASM9, output) {
                    @Override public void visitMethodInsn(int opcode, String owner, String method,
                                                          String type, boolean isInterface) {
                        if (owner.equals("gg/sona/eos/Eos") && opcode == Opcodes.INVOKEVIRTUAL && method.equals("createPlatform")
                            && type.equals("(L" + OPTIONS + ";)Lgg/sona/eos/EosPlatform;")) {
                            count[0]++;
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, TARGET, "oneforall$configureEos",
                                                  "(L" + OPTIONS + ";)L" + OPTIONS + ";", false);
                        }
                        super.visitMethodInsn(opcode, owner, method, type, isInterface);
                    }
                };
            }
            @Override public void visitEnd() {
                if (count[0] != 2) throw new IllegalArgumentException("Unexpected EOS factory call count.");
                MethodVisitor mv = super.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                    "oneforall$configureEos", "(L" + OPTIONS + ";)L" + OPTIONS + ";", null, null);
                mv.visitCode();
                set(mv, "setProductId", profile.product());
                set(mv, "setSandboxId", profile.sandbox());
                set(mv, "setDeploymentId", profile.deployment());
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitFieldInsn(Opcodes.GETSTATIC, CREDENTIALS, "Companion", "L" + CREDENTIALS + "$Companion;");
                mv.visitLdcInsn(profile.client());
                mv.visitLdcInsn(profile.key());
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CREDENTIALS + "$Companion", "of",
                    "(Ljava/lang/String;Ljava/lang/String;)L" + CREDENTIALS + ";", false);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, OPTIONS, "setClientCredentials", "(L" + CREDENTIALS + ";)V", false);
                set(mv, "setCacheDirectory", profile.cache());
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitInsn(Opcodes.ARETURN);
                mv.visitMaxs(0, 0);
                mv.visitEnd();
                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }

    static void set(MethodVisitor mv, String setter, String key) {
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitLdcInsn(key);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, OPTIONS, setter, "(Ljava/lang/String;)V", false);
    }

}
