package org.oneforall.eos;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/** Deny platform startup outside the selected deployment even if the optional bridge patch fails. */
final class SdkGuard {
    static final String TARGET = "gg/sona/eos/Eos";
    static final String OPTIONS = "gg/sona/eos/EosPlatformOptions";
    static final String PLATFORM = "Lgg/sona/eos/EosPlatform;";
    static final String FACTORY = "(L" + OPTIONS + ";)" + PLATFORM;

    static byte[] apply(byte[] bytes, AgentProfile profile) {
        if (profile == null) return disableFactories(bytes);
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        var count = new int[1];
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                       String signature, String[] exceptions) {
                MethodVisitor output = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (!name.equals("createPlatform") || !descriptor.equals(FACTORY)) return output;
                if ((access & (Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE | Opcodes.ACC_ABSTRACT)) != 0) {
                    throw new IllegalArgumentException("Unexpected EOS SDK factory");
                }
                count[0]++;
                return new MethodVisitor(Opcodes.ASM9, output) {
                    @Override public void visitCode() {
                        super.visitCode();
                        Label deny = new Label();
                        Label verified = new Label();
                        match(this, "getProductId", profile.product(), deny);
                        match(this, "getSandboxId", profile.sandbox(), deny);
                        match(this, "getDeploymentId", profile.deployment(), deny);
                        visitJumpInsn(Opcodes.GOTO, verified);
                        visitLabel(deny);
                        visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                        visitInsn(Opcodes.ACONST_NULL);
                        visitInsn(Opcodes.ARETURN);
                        visitLabel(verified);
                        visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                        visitLdcInsn(OidcGate.VERIFIED);
                        visitLdcInsn("true");
                        visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "setProperty",
                                "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false);
                        visitInsn(Opcodes.POP);
                    }
                };
            }
        }, 0);
        if (count[0] != 1) throw new IllegalArgumentException("Unrecognized EOS SDK factory");
        return writer.toByteArray();
    }

    static byte[] disableFactories(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        int[] count = {0};
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                       String signature, String[] exceptions) {
                if (!Type.getReturnType(descriptor).getDescriptor().equals(PLATFORM)) {
                    return super.visitMethod(access, name, descriptor, signature, exceptions);
                }
                if ((access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) return
                        super.visitMethod(access, name, descriptor, signature, exceptions);
                count[0]++;
                MethodVisitor replacement = super.visitMethod(access, name, descriptor, signature, exceptions);
                replacement.visitCode();
                replacement.visitInsn(Opcodes.ACONST_NULL);
                replacement.visitInsn(Opcodes.ARETURN);
                replacement.visitMaxs(0, 0);
                replacement.visitEnd();
                return null;
            }
        }, 0);
        return count[0] == 0 ? null : writer.toByteArray();
    }

    private static void match(MethodVisitor method, String getter, String expected, Label deny) {
        method.visitLdcInsn(expected);
        method.visitVarInsn(Opcodes.ALOAD, 1);
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, OPTIONS, getter, "()Ljava/lang/String;", false);
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z", false);
        method.visitJumpInsn(Opcodes.IFEQ, deny);
    }
}
