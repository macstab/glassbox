/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.RecordComponentVisitor;

import com.macstab.glassbox.rules.GlassBoxSpec;

/** Pass 1: reads one class file into a {@link ClassInfo}. */
public final class ClassScanner {

  /** The ASM API level used by all visitors. */
  public static final int API = Opcodes.ASM9;

  private ClassScanner() {}

  /**
   * Scans a class file.
   *
   * @param bytes the class file
   * @param withCode whether method bodies are read for call sites
   * @return what the class declares
   */
  public static ClassInfo scan(byte[] bytes, boolean withCode) {
    ClassReader reader = new ClassReader(bytes);
    Collector collector = new Collector(withCode);
    int flags = ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG;
    reader.accept(collector, withCode ? flags : flags | ClassReader.SKIP_CODE);
    return collector.result(ClassFiles.majorVersion(bytes));
  }

  private static final class Collector extends ClassVisitor {
    private final boolean withCode;
    private String name = "";
    private int access;
    private @Nullable String superName;
    private List<String> interfaces = List.of();
    private final List<String> annotations = new ArrayList<>();
    private @Nullable Map<String, Object> glassBox;
    private final List<ClassInfo.FieldInfo> fields = new ArrayList<>();
    private final List<ClassInfo.MethodInfo> methods = new ArrayList<>();
    private final List<ClassInfo.InnerClassEntry> innerClasses = new ArrayList<>();
    private final List<String> permittedSubclasses = new ArrayList<>();
    private final Map<String, String> recordComponents = new LinkedHashMap<>();
    private boolean hasEnclosingMethod;
    private final Set<ClassInfo.CallSite> callSites = new LinkedHashSet<>();

    Collector(boolean withCode) {
      super(API);
      this.withCode = withCode;
    }

    @Override
    public void visit(
        int version,
        int access,
        String name,
        @Nullable String signature,
        @Nullable String superName,
        String @Nullable [] interfaces) {
      this.name = name;
      this.access = access;
      this.superName = superName;
      this.interfaces = interfaces == null ? List.of() : List.of(interfaces);
    }

    @Override
    public void visitOuterClass(String owner, @Nullable String name, @Nullable String descriptor) {
      hasEnclosingMethod = true;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
      annotations.add(descriptor);
      if (GlassBoxSpec.ANNOTATION_DESCRIPTOR.equals(descriptor)) {
        Map<String, Object> values = new LinkedHashMap<>();
        glassBox = values;
        return new ValueCollector(values);
      }
      return null;
    }

    @Override
    public void visitPermittedSubclass(String permittedSubclass) {
      permittedSubclasses.add(permittedSubclass);
    }

    @Override
    public void visitInnerClass(
        String name, @Nullable String outerName, @Nullable String innerName, int access) {
      innerClasses.add(new ClassInfo.InnerClassEntry(name, outerName, innerName, access));
    }

    @Override
    public RecordComponentVisitor visitRecordComponent(
        String name, String descriptor, @Nullable String signature) {
      recordComponents.put(name, descriptor);
      return null;
    }

    @Override
    public FieldVisitor visitField(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        @Nullable Object value) {
      List<String> fieldAnnotations = new ArrayList<>();
      Map<String, Object> values = new LinkedHashMap<>();
      boolean[] annotated = {false};
      return new FieldVisitor(API) {
        @Override
        public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
          fieldAnnotations.add(annotationDescriptor);
          if (GlassBoxSpec.ANNOTATION_DESCRIPTOR.equals(annotationDescriptor)) {
            annotated[0] = true;
            return new ValueCollector(values);
          }
          return null;
        }

        @Override
        public void visitEnd() {
          fields.add(
              new ClassInfo.FieldInfo(
                  name,
                  descriptor,
                  access,
                  List.copyOf(fieldAnnotations),
                  annotated[0] ? values : null,
                  value != null));
        }
      };
    }

    @Override
    public MethodVisitor visitMethod(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        String @Nullable [] exceptions) {
      List<String> methodAnnotations = new ArrayList<>();
      Map<String, Object> values = new LinkedHashMap<>();
      boolean[] annotated = {false};
      return new MethodVisitor(API) {
        @Override
        public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
          methodAnnotations.add(annotationDescriptor);
          if (GlassBoxSpec.ANNOTATION_DESCRIPTOR.equals(annotationDescriptor)) {
            annotated[0] = true;
            return new ValueCollector(values);
          }
          return null;
        }

        @Override
        public void visitMethodInsn(
            int opcode, String owner, String methodName, String methodDescriptor, boolean itf) {
          if (withCode && (opcode == Opcodes.INVOKEVIRTUAL || opcode == Opcodes.INVOKEINTERFACE)) {
            callSites.add(new ClassInfo.CallSite(opcode, owner, methodName, methodDescriptor));
          }
        }

        @Override
        public void visitInvokeDynamicInsn(
            String indyName, String indyDescriptor, Handle bootstrap, Object... arguments) {
          if (withCode) {
            for (Object argument : arguments) {
              addHandle(argument);
            }
          }
        }

        @Override
        public void visitLdcInsn(Object value) {
          if (withCode) {
            addHandle(value);
          }
        }

        @Override
        public void visitEnd() {
          methods.add(
              new ClassInfo.MethodInfo(
                  name,
                  descriptor,
                  access,
                  List.copyOf(methodAnnotations),
                  annotated[0] ? values : null));
        }
      };
    }

    private void addHandle(Object value) {
      if (value instanceof Handle handle
          && (handle.getTag() == Opcodes.H_INVOKEVIRTUAL
              || handle.getTag() == Opcodes.H_INVOKEINTERFACE)) {
        int opcode =
            handle.getTag() == Opcodes.H_INVOKEVIRTUAL
                ? Opcodes.INVOKEVIRTUAL
                : Opcodes.INVOKEINTERFACE;
        callSites.add(
            new ClassInfo.CallSite(opcode, handle.getOwner(), handle.getName(), handle.getDesc()));
      }
    }

    ClassInfo result(int version) {
      return new ClassInfo(
          name,
          version,
          access,
          superName,
          interfaces,
          List.copyOf(annotations),
          glassBox,
          List.copyOf(fields),
          List.copyOf(methods),
          List.copyOf(innerClasses),
          Map.copyOf(recordComponents),
          hasEnclosingMethod,
          Set.copyOf(callSites),
          List.copyOf(permittedSubclasses));
    }
  }

  /** Collects annotation values: strings, booleans and string arrays. */
  private static final class ValueCollector extends AnnotationVisitor {
    private final Map<String, Object> values;

    ValueCollector(Map<String, Object> values) {
      super(API);
      this.values = values;
    }

    @Override
    public void visit(@Nullable String name, Object value) {
      if (name != null) {
        values.put(name, value);
      }
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
      List<String> items = new ArrayList<>();
      values.put(name, items);
      return new AnnotationVisitor(API) {
        @Override
        public void visit(@Nullable String itemName, Object value) {
          items.add(String.valueOf(value));
        }
      };
    }
  }
}
