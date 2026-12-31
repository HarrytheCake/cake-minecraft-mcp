package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.Log;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.Arrays;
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

/**
 * Lets the bridge send clicks and stops the game from capturing the real mouse. With the session's options it also keeps
 * new windows in the background and hides the real input from the game. Without an option its methods stay as they are; without {@link Hooks#installed} all do.
 */
public final class InputTransformer implements ClassFileTransformer {
	static final String GLFW = "org/lwjgl/glfw/GLFW";
	static final String MOUSE = "org/lwjgl/input/Mouse";
	static final String SDL_EVENTS = "org/lwjgl/sdl/SDLEvents";
	static final String SDL_VIDEO = "org/lwjgl/sdl/SDLVideo";
	static final String WINDOWS_DISPLAY = "org/lwjgl/opengl/WindowsDisplay";
	private static final String KEYBOARD = "org/lwjgl/input/Keyboard";
	private static final String SDL_MOUSE = "org/lwjgl/sdl/SDLMouse";
	private static final Set<String> LIBRARIES = new HashSet<>(Arrays.asList(GLFW, MOUSE, SDL_EVENTS, SDL_VIDEO, WINDOWS_DISPLAY));
	private static final String CREATE_WINDOW = "createWindow(Lorg/lwjgl/opengl/DrawableLWJGL;Lorg/lwjgl/opengl/DisplayMode;Ljava/awt/Canvas;II)";
	/** What LWJGL 2 calls in createWindow to bring the window to the front. Two are native, so the calls are changed instead. */
	private static final Set<String> TO_FRONT = new HashSet<>(Arrays.asList("showWindow", "setForegroundWindow", "grabFocus"));
	private static final int ASM = Opcodes.ASM9;

	private final Hooks hooks;
	/** class → methods, each with its descriptor up to the return type, which differs between versions */
	private final Map<String, Set<String>> targets = new HashMap<>();

	public InputTransformer(Hooks hooks) {
		this.hooks = hooks;
		change(GLFW, "glfwSetCursorPosCallback(JLorg/lwjgl/glfw/GLFWCursorPosCallbackI;)",
				"glfwSetMouseButtonCallback(JLorg/lwjgl/glfw/GLFWMouseButtonCallbackI;)",
				"glfwSetScrollCallback(JLorg/lwjgl/glfw/GLFWScrollCallbackI;)", "glfwSetKeyCallback(JLorg/lwjgl/glfw/GLFWKeyCallbackI;)",
				"glfwSetCharCallback(JLorg/lwjgl/glfw/GLFWCharCallbackI;)",
				"glfwSetCharModsCallback(JLorg/lwjgl/glfw/GLFWCharModsCallbackI;)", "glfwSetInputMode(JII)",
				"glfwSetCursorPos(JDD)", "glfwDestroyWindow(J)", "glfwGetKey(JI)");
		change(MOUSE, "next()", "getX()", "getY()", "setGrabbed(Z)", "setCursorPosition(II)");
		change(KEYBOARD, "next()", "getEventKey()", "getEventCharacter()", "getEventKeyState()", "isRepeatEvent()", "isKeyDown(I)");
		change(SDL_MOUSE, "SDL_SetWindowRelativeMouseMode(JZ)", "SDL_WarpMouseInWindow(JFF)");
		change("org/lwjgl/sdl/SDLKeyboard", "SDL_GetKeyboardState()", "SDL_GetModState()");
		change("net/minecraft/client/renderer/EntityRenderer", "getMouseOver(F)"); // trial: FastBuilder
		if (Tempo.isOn()) { // trial
			change("net/minecraft/server/MinecraftServer", "getCurrentTimeMillis()", "tick()");
			change("net/minecraft/client/Minecraft", "getSystemTime()", "runTick()");
		}
		if (hooks.quietStart) {
			change(GLFW, "nglfwCreateWindow(IIJJJ)"); // both variants of glfwCreateWindow end here
			change(SDL_VIDEO, "nSDL_CreateWindow(JIIJ)", "SDL_CreateWindowWithProperties(I)");
			change(WINDOWS_DISPLAY, CREATE_WINDOW, "destroyWindow()", "setResizable(Z)");
		}
		if (hooks.ignoreInput) {
			// glfwSet…Callback ends here with the callback's address, and turns the address of the previous one back into an object
			for (String kind : new String[] {"CursorPos", "MouseButton", "Scroll", "Key", "Char", "CharMods", "Preedit", "PreeditCandidate"}) {
				change(GLFW, "nglfwSet" + kind + "Callback(JJ)");
			}
			change(GLFW, "glfwGetMouseButton(JI)", "glfwGetCursorPos(J[D[D)",
					"glfwGetCursorPos(JLjava/nio/DoubleBuffer;Ljava/nio/DoubleBuffer;)");
			change(SDL_EVENTS, "SDL_PollEvent(Lorg/lwjgl/sdl/SDL_Event;)");
			for (String kind : new String[] {"", "Relative", "Global"}) {
				change(SDL_MOUSE, "SDL_Get" + kind + "MouseState(Ljava/nio/FloatBuffer;Ljava/nio/FloatBuffer;)");
			}
			// without poll LWJGL 2 fetches nothing from the system: no events, and every value stays at rest
			change(MOUSE, "poll()");
			change(KEYBOARD, "poll()");
		}
	}

	private void change(String type, String... methods) {
		targets.computeIfAbsent(type, t -> new HashSet<>()).addAll(Arrays.asList(methods));
	}

	@Override
	public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
		if (LIBRARIES.contains(name)) hooks.loaded(name, loader);
		Set<String> methods = targets.get(name);
		if (methods == null) return null;
		try {
			ClassReader reader = new ClassReader(bytes);
			ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
			Set<String> missing = new HashSet<>(methods);
			reader.accept(new Changer(writer, name, missing), 0);
			missing.removeIf(method -> method.contains("Preedit")); // half-typed text of an input method; only since LWJGL 3.4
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
			if (name.equals("createWindow")) {
				missing.addAll(TO_FRONT);
				return new QuietCalls(out);
			}
			if (name.equals("setResizable")) {
				missing.add("setWindowPos");
				return new QuietPosition(out);
			}
			return new Head(out, owner, access, name, descriptor, frames);
		}

		/** Sends the calls that bring the window to the front through methods of our own, which ask the hook first. */
		private final class QuietCalls extends MethodVisitor {
			QuietCalls(MethodVisitor out) {
				super(ASM, out);
			}

			@Override
			public void visitMethodInsn(int opcode, String type, String name, String descriptor, boolean isInterface) {
				boolean change = type.equals(owner) && missing.remove(name);
				super.visitMethodInsn(opcode, type, change ? added(opcode, name, descriptor) : name, descriptor, isInterface);
			}
		}

		/** Changing the frame of a window activates it, unless the flags, the last argument, say otherwise. */
		private final class QuietPosition extends MethodVisitor {
			private static final long SWP_NOACTIVATE = 0x10;

			QuietPosition(MethodVisitor out) {
				super(ASM, out);
			}

			@Override
			public void visitMethodInsn(int opcode, String type, String name, String descriptor, boolean isInterface) {
				if (type.equals(owner) && name.equals("setWindowPos") && descriptor.contains("J)")) {
					missing.remove(name);
					super.visitLdcInsn(SWP_NOACTIVATE);
					super.visitInsn(Opcodes.LOR);
				}
				super.visitMethodInsn(opcode, type, name, descriptor, isInterface);
			}
		}

		private String added(int opcode, String name, String descriptor) {
			String added = "cakeminecraftmcp$" + name;
			boolean isStatic = opcode == Opcodes.INVOKESTATIC;
			int access = Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC | (isStatic ? Opcodes.ACC_STATIC : 0);
			MethodVisitor method = new Head(cv.visitMethod(access, added, descriptor, null, null), owner, access, name, descriptor, frames);
			method.visitCode();
			int slot = 0;
			if (!isStatic) method.visitVarInsn(Opcodes.ALOAD, slot++);
			for (Type arg : Type.getArgumentTypes(descriptor)) {
				method.visitVarInsn(arg.getOpcode(Opcodes.ILOAD), slot);
				slot += arg.getSize();
			}
			method.visitMethodInsn(opcode, owner, name, descriptor, false);
			method.visitInsn(Opcodes.RETURN);
			method.visitMaxs(0, 0);
			method.visitEnd();
			return added;
		}
	}

	/** Adds code before a method's own code. */
	private static final class Head extends MethodVisitor {
		private final String owner;
		private final String name;
		private final Type[] args;
		private final Type result;
		private final int firstSlot;
		private final boolean frames;

		Head(MethodVisitor out, String owner, int access, String name, String descriptor, boolean frames) {
			super(ASM, out);
			this.owner = owner;
			this.name = name;
			this.args = Type.getArgumentTypes(descriptor);
			this.result = Type.getReturnType(descriptor);
			this.firstSlot = (access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
			this.frames = frames;
		}

		@Override
		public void visitCode() {
			super.visitCode();
			Label original = new Label();
			pushHook();
			visitJumpInsn(Opcodes.IFNULL, original);
			switch (name) {
				case "glfwSetInputMode": // the last argument = (int) hook(…)
				case "showWindow":
					callHook();
					unbox("java/lang/Integer", "intValue", "()I");
					visitVarInsn(Opcodes.ISTORE, lastSlot());
					break;
				case "setGrabbed": // the last argument becomes false
				case "SDL_SetWindowRelativeMouseMode":
					visitInsn(Opcodes.ICONST_0);
					visitVarInsn(Opcodes.ISTORE, lastSlot());
					break;
				case "glfwSetCursorPos": // moves the real mouse: do nothing
				case "setCursorPosition":
				case "SDL_WarpMouseInWindow":
					visitInsn(Opcodes.RETURN);
					break;
				case "next":
					if (owner.equals(MOUSE)) {
						callHook();
						visitTypeInsn(Opcodes.CHECKCAST, "[I");
						ifAnswered(original, "[I", this::nextFromHook);
						break;
					}
					// the keyboard's getters ask the hook themselves
				default:
					callHook();
					ifAnswered(original, "java/lang/Object", this::returnAnswer);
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
			visitLdcInsn(name.equals("next") ? owner.substring(owner.lastIndexOf('/') + 1) + ".next" : name);
			visitInsn(Opcodes.AASTORE);
			int slot = firstSlot;
			for (int i = 0; i < args.length; i++) {
				visitInsn(Opcodes.DUP);
				visitIntInsn(Opcodes.BIPUSH, i + 1);
				visitVarInsn(args[i].getOpcode(Opcodes.ILOAD), slot);
				if (args[i] == Type.LONG_TYPE) box("java/lang/Long", "(J)Ljava/lang/Long;");
				if (args[i] == Type.FLOAT_TYPE) box("java/lang/Float", "(F)Ljava/lang/Float;");
				if (args[i] == Type.INT_TYPE) box("java/lang/Integer", "(I)Ljava/lang/Integer;");
				visitInsn(Opcodes.AASTORE);
				slot += args[i].getSize();
			}
			visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/function/Function", "apply", "(Ljava/lang/Object;)Ljava/lang/Object;", true);
		}

		private void box(String type, String descriptor) {
			visitMethodInsn(Opcodes.INVOKESTATIC, type, "valueOf", descriptor, false);
		}

		private int lastSlot() {
			int slot = firstSlot;
			for (int i = 0; i < args.length - 1; i++) slot += args[i].getSize();
			return slot;
		}

		/** Null: go on with the method's own code. Otherwise the answer stays on the stack: a local variable would change the frame. */
		private void ifAnswered(Label original, String type, Runnable then) {
			Label found = new Label();
			visitInsn(Opcodes.DUP);
			visitJumpInsn(Opcodes.IFNONNULL, found);
			visitInsn(Opcodes.POP);
			visitJumpInsn(Opcodes.GOTO, original);
			visitLabel(found);
			if (frames) visitFrame(Opcodes.F_SAME1, 0, null, 1, new Object[] {type});
			then.run();
		}

		/** The method returns the hook's answer; any answer will do if it returns nothing. */
		private void returnAnswer() {
			switch (result.getSort()) {
				case Type.VOID:
					break;
				case Type.LONG:
					unbox("java/lang/Long", "longValue", "()J");
					break;
				case Type.INT:
					unbox("java/lang/Integer", "intValue", "()I");
					break;
				case Type.SHORT:
					unbox("java/lang/Short", "shortValue", "()S");
					break;
				case Type.CHAR:
					unbox("java/lang/Character", "charValue", "()C");
					break;
				case Type.BOOLEAN:
					unbox("java/lang/Boolean", "booleanValue", "()Z");
					break;
				default:
					visitTypeInsn(Opcodes.CHECKCAST, result.getInternalName());
			}
			visitInsn(result.getOpcode(Opcodes.IRETURN));
		}

		private void unbox(String type, String method, String descriptor) {
			visitTypeInsn(Opcodes.CHECKCAST, type);
			visitMethodInsn(Opcodes.INVOKEVIRTUAL, type, method, descriptor, false);
		}

		/** The answer is an int[]: fill the event fields and return true. */
		private void nextFromHook() {
			putFromEvent(0, "eventButton", "I");
			putFromEvent(1, "eventState", "Z");
			putFromEvent(2, "event_x", "I");
			putFromEvent(3, "event_y", "I");
			putFromEvent(2, "x", "I");
			putFromEvent(3, "y", "I");
			putFromEvent(4, "event_dwheel", "I");
			visitInsn(Opcodes.POP);
			for (String field : new String[] {"event_dx", "event_dy"}) {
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
