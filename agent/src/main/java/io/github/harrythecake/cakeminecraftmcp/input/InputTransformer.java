package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.Log;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/** Lets the bridge send clicks and stops the game from capturing the real mouse. Without {@link Hooks} nothing changes. */
public final class InputTransformer implements ClassFileTransformer {
	static final String GLFW = "org/lwjgl/glfw/GLFW";
	static final String MOUSE = "org/lwjgl/input/Mouse";
	private static final String SDL_MOUSE = "org/lwjgl/sdl/SDLMouse";
	static final String SDL_EVENTS = "org/lwjgl/sdl/SDLEvents";
	private static final int ASM = Opcodes.ASM9;

	/** class → methods, each with its descriptor up to the return type, which differs between versions */
	private static final Map<String, Set<String>> TARGETS = new HashMap<>();

	static {
		TARGETS.put(GLFW, set("glfwSetCursorPosCallback(JLorg/lwjgl/glfw/GLFWCursorPosCallbackI;)",
				"glfwSetMouseButtonCallback(JLorg/lwjgl/glfw/GLFWMouseButtonCallbackI;)", "glfwSetInputMode(JII)",
				"glfwSetCursorPos(JDD)"));
		TARGETS.put(MOUSE, set("next()", "setGrabbed(Z)", "setCursorPosition(II)"));
		TARGETS.put(SDL_MOUSE, set("SDL_SetWindowRelativeMouseMode(JZ)", "SDL_WarpMouseInWindow(JFF)"));
	}

	private final Hooks hooks;

	public InputTransformer(Hooks hooks) {
		this.hooks = hooks;
	}

	private static Set<String> set(String... values) {
		return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
	}

	@Override
	public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
		if (GLFW.equals(name) || MOUSE.equals(name) || SDL_EVENTS.equals(name)) hooks.loaded(name, loader);
		Set<String> targets = name == null ? null : TARGETS.get(name);
		if (targets == null) return null;
		try {
			ClassReader reader = new ClassReader(bytes);
			ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
			Set<String> missing = new HashSet<>(targets);
			reader.accept(new Changer(writer, name, missing), 0);
			if (!missing.isEmpty()) Log.line("input: " + name + " has no " + missing);
			return writer.toByteArray();
		} catch (Throwable t) { // Java would swallow it without a word
			Log.line("input: " + name + " is unchanged: " + t);
			return null;
		}
	}

	private static final class Changer extends ClassVisitor {
		private final String owner;
		private final Set<String> missing;
		private boolean frames;

		Changer(ClassVisitor out, String owner, Set<String> missing) {
			super(ASM, out);
			this.owner = owner;
			this.missing = missing;
		}

		@Override
		public void visit(int version, int access, String name, String signature, String parent, String[] interfaces) {
			frames = (version & 0xFFFF) >= Opcodes.V1_6;
			super.visit(version, access, name, signature, parent, interfaces);
		}

		@Override
		public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
			MethodVisitor out = super.visitMethod(access, name, descriptor, signature, exceptions);
			if (!missing.remove(name + descriptor.substring(0, descriptor.indexOf(')') + 1))) return out;
			return new Head(out, owner, name, Type.getArgumentTypes(descriptor), frames);
		}
	}

	/** Adds code before a static method's own code. */
	private static final class Head extends MethodVisitor {
		private final String owner;
		private final String name;
		private final Type[] args;
		private final boolean frames;

		Head(MethodVisitor out, String owner, String name, Type[] args, boolean frames) {
			super(ASM, out);
			this.owner = owner;
			this.name = name;
			this.args = args;
			this.frames = frames;
		}

		@Override
		public void visitCode() {
			super.visitCode();
			Label original = new Label();
			pushHook();
			visitJumpInsn(Opcodes.IFNULL, original);
			switch (name) {
				case "glfwSetCursorPosCallback":
				case "glfwSetMouseButtonCallback":
					callHook();
					visitInsn(Opcodes.POP);
					break;
				case "glfwSetInputMode": // value = (int) hook(…)
					callHook();
					visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Integer");
					visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Integer", "intValue", "()I", false);
					visitVarInsn(Opcodes.ISTORE, 3);
					break;
				case "setGrabbed": // the last argument becomes false
					visitInsn(Opcodes.ICONST_0);
					visitVarInsn(Opcodes.ISTORE, 0);
					break;
				case "SDL_SetWindowRelativeMouseMode":
					visitInsn(Opcodes.ICONST_0);
					visitVarInsn(Opcodes.ISTORE, 2);
					break;
				case "next":
					nextFromHook(original);
					break;
				default: // moves the real mouse: do nothing
					visitInsn(Opcodes.RETURN);
			}
			visitLabel(original);
			if (frames) visitFrame(Opcodes.F_SAME, 0, null, 0, null);
			visitInsn(Opcodes.NOP); // the method's own first frame must not land on ours
		}

		/** ClassLoader.getSystemClassLoader().loadClass("…Hooks").getField("installed").get(null) */
		private void pushHook() {
			visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/ClassLoader", "getSystemClassLoader", "()Ljava/lang/ClassLoader;", false);
			visitLdcInsn(Hooks.class.getName());
			visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/ClassLoader", "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;", false);
			visitLdcInsn("installed");
			visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getField", "(Ljava/lang/String;)Ljava/lang/reflect/Field;", false);
			visitInsn(Opcodes.ACONST_NULL);
			visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/reflect/Field", "get", "(Ljava/lang/Object;)Ljava/lang/Object;", false);
		}

		/** Leaves the hook's answer to {name, arguments…} on the stack. */
		private void callHook() {
			pushHook();
			visitTypeInsn(Opcodes.CHECKCAST, "java/util/function/Function");
			visitIntInsn(Opcodes.BIPUSH, args.length + 1);
			visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Object");
			visitInsn(Opcodes.DUP);
			visitInsn(Opcodes.ICONST_0);
			visitLdcInsn(name);
			visitInsn(Opcodes.AASTORE);
			int slot = 0;
			for (int i = 0; i < args.length; i++) {
				visitInsn(Opcodes.DUP);
				visitIntInsn(Opcodes.BIPUSH, i + 1);
				visitVarInsn(args[i].getOpcode(Opcodes.ILOAD), slot);
				if (args[i] == Type.LONG_TYPE) box("java/lang/Long", "(J)Ljava/lang/Long;");
				if (args[i] == Type.INT_TYPE) box("java/lang/Integer", "(I)Ljava/lang/Integer;");
				visitInsn(Opcodes.AASTORE);
				slot += args[i].getSize();
			}
			visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/function/Function", "apply", "(Ljava/lang/Object;)Ljava/lang/Object;", true);
		}

		private void box(String type, String descriptor) {
			visitMethodInsn(Opcodes.INVOKESTATIC, type, "valueOf", descriptor, false);
		}

		/** int[] e = hook("next"); if (e != null) { fill the event fields; return true; } */
		private void nextFromHook(Label original) {
			callHook();
			visitTypeInsn(Opcodes.CHECKCAST, "[I");
			// no local variable: it would change the frame. The event stays on the stack until it is used up.
			Label found = new Label();
			visitInsn(Opcodes.DUP);
			visitJumpInsn(Opcodes.IFNONNULL, found);
			visitInsn(Opcodes.POP);
			visitJumpInsn(Opcodes.GOTO, original);
			visitLabel(found);
			if (frames) visitFrame(Opcodes.F_SAME1, 0, null, 1, new Object[] {"[I"});
			putFromEvent(0, "eventButton", "I");
			putFromEvent(1, "eventState", "Z");
			putFromEvent(2, "event_x", "I");
			putFromEvent(3, "event_y", "I");
			putFromEvent(2, "x", "I");
			putFromEvent(3, "y", "I");
			visitInsn(Opcodes.POP);
			for (String field : new String[] {"event_dx", "event_dy", "event_dwheel"}) {
				visitInsn(Opcodes.ICONST_0);
				visitFieldInsn(Opcodes.PUTSTATIC, owner, field, "I");
			}
			visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "nanoTime", "()J", false);
			visitFieldInsn(Opcodes.PUTSTATIC, owner, "event_nanos", "J");
			visitInsn(Opcodes.ICONST_1);
			visitInsn(Opcodes.IRETURN);
		}

		private void putFromEvent(int index, String field, String type) {
			visitInsn(Opcodes.DUP);
			visitInsn(Opcodes.ICONST_0 + index);
			visitInsn(Opcodes.IALOAD);
			visitFieldInsn(Opcodes.PUTSTATIC, owner, field, type);
		}
	}
}
