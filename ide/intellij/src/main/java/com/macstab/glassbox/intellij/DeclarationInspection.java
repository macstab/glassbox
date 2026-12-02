/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.modcommand.ActionContext;
import com.intellij.modcommand.ModPsiUpdater;
import com.intellij.modcommand.Presentation;
import com.intellij.modcommand.PsiUpdateModCommandAction;
import com.intellij.psi.JavaElementVisitor;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiTypeElement;
import com.intellij.psi.PsiVariable;
import com.macstab.glassbox.rules.DeclarationValidator;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/**
 * The declaration checks of the build, in the editor, with their rule ids: {@code @GlassBox} in
 * main code (GB01xx) and {@code @GlassBoxFor} in test code (patterns that match nothing, GB0203 and
 * GB0207, types that cannot be opened, GB0204).
 */
public final class DeclarationInspection extends LocalInspectionTool {

  /** Creates the inspection; the platform instantiates it. */
  public DeclarationInspection() {}

  @Override
  public PsiElementVisitor buildVisitor(ProblemsHolder holder, boolean isOnTheFly) {
    boolean test = GlassBoxErrorFilter.isTestCode(holder.getFile());
    return new JavaElementVisitor() {
      @Override
      public void visitAnnotation(PsiAnnotation annotation) {
        super.visitAnnotation(annotation);
        String name = annotation.getQualifiedName();
        if (!test && Openers.GLASSBOX.equals(name)) {
          glassBox(annotation, holder);
        } else if (test && Openers.GLASSBOX_FOR.equals(name)) {
          glassBoxFor(annotation, holder);
        }
      }
    };
  }

  private static void glassBox(PsiAnnotation annotation, ProblemsHolder holder) {
    if (!(annotation.getOwner() instanceof com.intellij.psi.PsiModifierList modifiers)
        || !(modifiers.getParent() instanceof PsiMember member)) {
      return;
    }
    ElementInfo element = OpenedMembers.describe(member);
    Map<String, Object> values = OpenedMembers.values(annotation);
    if (element == null || values == null) {
      return;
    }
    Diagnostics diagnostics = new Diagnostics(OpenedMembers.policy(annotation));
    GlassBoxSpec spec = GlassBoxSpec.parse(values, element, diagnostics);
    boolean openable = DeclarationValidator.validate(element, spec, diagnostics);
    if (openable
        && member instanceof PsiClass type
        && !spec.selectsMembers()
        && !type.isInterface()
        && !type.isEnum()
        && !type.isAnnotationType()
        && !type.isRecord()
        && type.getConstructors().length == 0
        && spec.visibility().isWiderThan(element.visibility())) {
      diagnostics.report(
          RuleId.GB0111,
          element,
          "the implicit constructor stays "
              + element.visibility().keyword()
              + "; add constructors = true to open it as well");
    }
    for (Diagnostic diagnostic : diagnostics.all()) {
      holder.registerProblem(
          annotation, "[" + diagnostic.rule() + "] " + diagnostic.message(), type(diagnostic));
    }
  }

  private static void glassBoxFor(PsiAnnotation annotation, ProblemsHolder holder) {
    Map<String, Object> values = OpenedMembers.values(annotation);
    if (values == null || !literalSyntax(annotation)) {
      holder.registerProblem(
          annotation,
          "[GB0205] @GlassBoxFor attribute values must be literals: GlassBox reads them before the tests compile",
          ProblemHighlightType.GENERIC_ERROR);
      return;
    }
    PsiClass target = target(annotation, values, holder);
    if (target == null) {
      return;
    }
    Diagnostics diagnostics = new Diagnostics(OpenedMembers.policy(annotation));
    GlassBoxForSpec spec = GlassBoxForSpec.parse(values, "@GlassBoxFor", diagnostics);
    for (Diagnostic diagnostic : diagnostics.all()) {
      holder.registerProblem(
          annotation, "[" + diagnostic.rule() + "] " + diagnostic.message(), type(diagnostic));
    }
    check(
        annotation,
        holder,
        spec,
        target,
        "fields",
        spec.fields(),
        fieldNames(target, false),
        fieldNames(target, true));
    check(
        annotation,
        holder,
        spec,
        target,
        "methods",
        spec.methods(),
        methodNames(target, false),
        methodNames(target, true));
    check(annotation, holder, spec, target, "types", spec.types(), typeNames(target), List.of());
  }

  /**
   * Whether every attribute of {@code @GlassBoxFor} is literal syntax, not merely a
   * compile-time-constant value: GB0205 is about what the pre-compile declaration scan can read, so
   * a reference to a {@code static final} field is rejected even though it resolves to a literal
   * value, the same as the javac plugin's {@code TestCodeChecker}.
   */
  private static boolean literalSyntax(PsiAnnotation annotation) {
    for (com.intellij.psi.PsiNameValuePair attribute :
        annotation.getParameterList().getAttributes()) {
      String name = attribute.getAttributeName() == null ? "value" : attribute.getAttributeName();
      com.intellij.psi.PsiAnnotationMemberValue value = attribute.getValue();
      if (value != null && !literalSyntax(name, value)) {
        return false;
      }
    }
    return true;
  }

  private static boolean literalSyntax(
      String attribute, com.intellij.psi.PsiAnnotationMemberValue value) {
    if (value instanceof com.intellij.psi.PsiArrayInitializerMemberValue array) {
      for (com.intellij.psi.PsiAnnotationMemberValue item : array.getInitializers()) {
        if (!literalSyntax(attribute, item)) {
          return false;
        }
      }
      return true;
    }
    if (value instanceof com.intellij.psi.PsiLiteralExpression) {
      return true;
    }
    if (attribute.equals("type")
        && value instanceof com.intellij.psi.PsiClassObjectAccessExpression) {
      return true;
    }
    return value instanceof com.intellij.psi.PsiReferenceExpression reference
        && reference.resolve() instanceof com.intellij.psi.PsiEnumConstant;
  }

  private static @org.jetbrains.annotations.Nullable PsiClass target(
      PsiAnnotation annotation, Map<String, Object> values, ProblemsHolder holder) {
    if (annotation.getOwner() instanceof com.intellij.psi.PsiModifierList modifiers
        && modifiers.getParent() instanceof PsiVariable variable) {
      PsiTypeElement typeElement = variable.getTypeElement();
      if (typeElement != null && typeElement.isInferredType()) {
        holder.registerProblem(
            annotation,
            "[GB0204] @GlassBoxFor needs the declared type; write the type instead of var",
            ProblemHighlightType.GENERIC_ERROR);
        return null;
      }
      if (!(variable.getType() instanceof PsiClassType classType) || classType.resolve() == null) {
        holder.registerProblem(
            annotation,
            "[GB0204] @GlassBoxFor opens classes; "
                + variable.getType().getPresentableText()
                + " is not a class type",
            ProblemHighlightType.GENERIC_ERROR);
        return null;
      }
      return jdkCheck(classType.resolve(), annotation, holder);
    }
    if (values.get("typeName") instanceof String binary && !binary.isBlank()) {
      PsiClass found =
          JavaPsiFacade.getInstance(annotation.getProject())
              .findClass(binary.replace('$', '.'), annotation.getResolveScope());
      if (found == null) {
        holder.registerProblem(
            annotation,
            "[GB0204] " + binary + " is not on the test classpath",
            ProblemHighlightType.GENERIC_ERROR);
      }
      return found == null ? null : jdkCheck(found, annotation, holder);
    }
    if (values.get("type") instanceof PsiClass type) {
      return jdkCheck(type, annotation, holder);
    }
    holder.registerProblem(
        annotation,
        "[GB0103] @GlassBoxFor on a test class needs type = X.class or typeName = \"...\"",
        ProblemHighlightType.GENERIC_ERROR);
    return null;
  }

  private static @org.jetbrains.annotations.Nullable PsiClass jdkCheck(
      PsiClass type, PsiAnnotation annotation, ProblemsHolder holder) {
    String name = type.getQualifiedName();
    if (name != null
        && (name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jdk."))) {
      holder.registerProblem(
          annotation,
          "[GB0204] " + name + " is a JDK class; JDK classes cannot be opened",
          ProblemHighlightType.GENERIC_ERROR);
      return null;
    }
    return type;
  }

  private static void check(
      PsiAnnotation annotation,
      ProblemsHolder holder,
      GlassBoxForSpec spec,
      PsiClass target,
      String attribute,
      List<Pattern> patterns,
      List<String> own,
      List<String> inherited) {
    for (Pattern pattern : patterns) {
      if (own.stream().anyMatch(name -> pattern.matcher(name).matches())) {
        continue;
      }
      if (!spec.inherited()
          && inherited.stream().anyMatch(name -> pattern.matcher(name).matches())) {
        holder.registerProblem(
            annotation,
            "[GB0207] "
                + attribute
                + " pattern \""
                + pattern.pattern()
                + "\" matches only members of a superclass of "
                + target.getName()
                + "; add inherited = true",
            ProblemHighlightType.GENERIC_ERROR,
            LocalQuickFix.from(new AddInheritedFix(annotation)));
      } else if (spec.inherited()
          && inherited.stream().anyMatch(name -> pattern.matcher(name).matches())) {
        continue;
      } else {
        holder.registerProblem(
            annotation,
            "[GB0203] "
                + attribute
                + " pattern \""
                + pattern.pattern()
                + "\" matches nothing in "
                + target.getName(),
            ProblemHighlightType.GENERIC_ERROR);
      }
    }
  }

  private static List<String> fieldNames(PsiClass type, boolean inherited) {
    List<String> names = new ArrayList<>();
    for (PsiField field : inherited ? type.getAllFields() : type.getFields()) {
      names.add(field.getName());
    }
    return names;
  }

  private static List<String> methodNames(PsiClass type, boolean inherited) {
    List<String> names = new ArrayList<>();
    for (PsiMethod method : inherited ? type.getAllMethods() : type.getMethods()) {
      if (!method.isConstructor()) {
        names.add(method.getName());
      }
    }
    return names;
  }

  private static List<String> typeNames(PsiClass type) {
    List<String> names = new ArrayList<>();
    for (PsiClass nested : type.getInnerClasses()) {
      names.add(nested.getName());
    }
    return names;
  }

  private static ProblemHighlightType type(Diagnostic diagnostic) {
    return diagnostic.severity() == Severity.ERROR
        ? ProblemHighlightType.GENERIC_ERROR
        : diagnostic.severity() == Severity.WARN
            ? ProblemHighlightType.WARNING
            : ProblemHighlightType.WEAK_WARNING;
  }

  /** GB0207: adds {@code inherited = true}. */
  static final class AddInheritedFix extends PsiUpdateModCommandAction<PsiAnnotation> {
    AddInheritedFix(PsiAnnotation annotation) {
      super(annotation);
    }

    @Override
    public String getFamilyName() {
      return "Add inherited = true";
    }

    @Override
    protected Presentation getPresentation(ActionContext context, PsiAnnotation annotation) {
      return Presentation.of(getFamilyName());
    }

    @Override
    protected void invoke(ActionContext context, PsiAnnotation annotation, ModPsiUpdater updater) {
      var value =
          JavaPsiFacade.getElementFactory(annotation.getProject())
              .createExpressionFromText("true", annotation);
      annotation.setDeclaredAttributeValue("inherited", value);
    }
  }
}
