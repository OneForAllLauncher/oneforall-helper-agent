package org.oneforall.eos;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Keep OneForAll's EOS authorization code and token endpoints off the fallback path. */
final class OidcGate {
    static final String TARGET = "org/polyfrost/polyplus/client/network/http/OidcApi";
    static final String VERIFIED = "oneforall.internal.eos.deploymentVerified";
    private static final String ARG = "Ljava/lang/String;";
    private static final String SUSPEND = "Lkotlin/coroutines/Continuation;)Ljava/lang/Object;";

    static byte[] apply(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        var hooks = new int[2];
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                       String signature, String[] exceptions) {
                MethodVisitor output = super.visitMethod(access, name, descriptor, signature, exceptions);
                boolean code = name.startsWith("authorize-") && descriptor.equals("(" + ARG.repeat(3) + SUSPEND);
                boolean token = name.startsWith("token-") && descriptor.equals("(" + ARG.repeat(4) + SUSPEND);
                if ((!code && !token) || (access & (Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE | Opcodes.ACC_ABSTRACT)) != 0) {
                    return output;
                }
                hooks[code ? 0 : 1]++;
                return new MethodVisitor(Opcodes.ASM9, output) {
                    @Override public void visitCode() {
                        super.visitCode();
                        Label allowed = new Label();
                        visitLdcInsn(VERIFIED);
                        visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean", "getBoolean",
                                "(Ljava/lang/String;)Z", false);
                        visitJumpInsn(Opcodes.IFNE, allowed);
                        visitTypeInsn(Opcodes.NEW, "java/lang/IllegalStateException");
                        visitInsn(Opcodes.DUP);
                        visitLdcInsn("OneForAll EOS is unavailable for this launch");
                        visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/IllegalStateException", "<init>",
                                "(Ljava/lang/String;)V", false);
                        visitMethodInsn(Opcodes.INVOKESTATIC, "kotlin/ResultKt", "createFailure",
                                "(Ljava/lang/Throwable;)Ljava/lang/Object;", false);
                        visitInsn(Opcodes.ARETURN);
                        visitLabel(allowed);
                        visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                    }
                };
            }
        }, 0);
        if (hooks[0] != 1 || hooks[1] != 1) throw new IllegalArgumentException("Unrecognized EOS OIDC boundary");
        return writer.toByteArray();
    }
}
