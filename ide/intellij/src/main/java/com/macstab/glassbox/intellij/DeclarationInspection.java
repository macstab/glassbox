/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.intellij.codeInsight.template.impl.ConstantNode;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.modcommand.ActionContext;
import com.intellij.modcommand.ModPsiUpdater;
import com.intellij.modcommand.ModTemplateBuilder;
import com.intellij.modcommand.Presentation;
import com.intellij.modcommand.PsiUpdateModCommandAction;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.JavaElementVisitor;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiNameValuePair;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypeElement;
import com.intellij.psi.PsiVariable;
import com.macstab.glassbox.rules.DeclarationValidator;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.GlassBoxAuditSpec;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.OpeningSuggestions;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.TestCodeMessages;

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
    Policy policy = OpenedMembers.policy(annotation);
    Diagnostics diagnostics = new Diagnostics(policy);
    GlassBoxSpec spec = GlassBoxSpec.parse(values, element, diagnostics);
    boolean openable = DeclarationValidator.validate(element, spec, diagnostics);
    if (DeclarationValidator.unsupportedReason(element).isEmpty()) {
      checkAudit(modifiers, element, diagnostics);
    }
    if (openable
        && member instanceof PsiClass type
        && !spec.selects(ElementKind.CONSTRUCTOR)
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
    List<String> missing = missing(annotation, OpeningSuggestions.requiredAttributes(policy));
    register(annotation, holder, diagnostics, missing, member);
  }

  /**
   * GB0108: the audit sits on the element itself, a type's audit does not cover its members. An
   * audit whose values cannot be read is left alone rather than reported as missing.
   */
  private static void checkAudit(
      com.intellij.psi.PsiModifierList modifiers, ElementInfo element, Diagnostics diagnostics) {
    PsiAnnotation audit = modifiers.findAnnotation(GlassBoxAuditSpec.ANNOTATION_TYPE);
    Map<String, Object> values = OpenedMembers.values(audit);
    if (audit == null || values != null) {
      DeclarationValidator.checkAudit(
          element, values == null ? null : GlassBoxAuditSpec.parse(values), diagnostics);
    }
  }

  /**
   * Reports the findings at the annotation; the first GB0110, GB0112 or GB0113 with the fix that
   * adds the {@code missing} attributes, if there are any, and GB0108 with the fix that adds the
   * audit to {@code audited}, the member of a {@code @GlassBox} ({@code null} for
   * {@code @GlassBoxFor}, which has no audit).
   */
  private static void register(
      PsiAnnotation annotation,
      ProblemsHolder holder,
      Diagnostics diagnostics,
      List<String> missing,
      @org.jetbrains.annotations.Nullable PsiMember audited) {
    boolean offered = missing.isEmpty();
    for (Diagnostic diagnostic : diagnostics.all()) {
      boolean incomplete =
          diagnostic.rule() == RuleId.GB0110
              || diagnostic.rule() == RuleId.GB0112
              || diagnostic.rule() == RuleId.GB0113;
      LocalQuickFix[] fixes = LocalQuickFix.EMPTY_ARRAY;
      if (incomplete && !offered) {
        fixes =
            new LocalQuickFix[] {
              LocalQuickFix.from(new AddMissingAttributesFix(annotation, missing))
            };
        offered = true;
      }
      if (audited != null && diagnostic.rule() == RuleId.GB0108) {
        fixes = new LocalQuickFix[] {LocalQuickFix.from(new AddAuditAction(audited))};
      }
      holder.registerProblem(annotation, diagnostic.format(), type(diagnostic), fixes);
    }
  }

  /** The required attributes the annotation does not declare at all; the short form is value. */
  private static List<String> missing(PsiAnnotation annotation, List<String> required) {
    List<String> missing = new ArrayList<>(required);
    for (PsiNameValuePair attribute : annotation.getParameterList().getAttributes()) {
      missing.remove(attribute.getAttributeName());
    }
    return missing;
  }

  private static void glassBoxFor(PsiAnnotation annotation, ProblemsHolder holder) {
    Map<String, Object> values = OpenedMembers.values(annotation);
    String nonLiteral = nonLiteralAttribute(annotation);
    if (values == null || nonLiteral != null) {
      holder.registerProblem(
          annotation,
          TestCodeMessages.format(
              RuleId.GB0205,
              elementName(annotation),
              TestCodeMessages.literal(nonLiteral == null ? "value" : nonLiteral)),
          ProblemHighlightType.GENERIC_ERROR);
      return;
    }
    PsiClass target = target(annotation, values, holder);
    if (target == null) {
      return;
    }
    Policy policy = OpenedMembers.policy(annotation);
    Diagnostics diagnostics = new Diagnostics(policy);
    GlassBoxForSpec spec = GlassBoxForSpec.parse(values, "@GlassBoxFor", diagnostics);
    // The reason of @GlassBoxFor is its reason attribute; it has no until yet.
    // The false case is not reached today: the rules always require the reason of @GlassBoxFor; it
    // is kept for a future policy that does not require it.
    boolean reason = OpeningSuggestions.requiredAttributesForGlassBoxFor().contains("value");
    register(
        annotation,
        holder,
        diagnostics,
        missing(annotation, reason ? List.of("reason") : List.of()),
        null);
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
    // Constructors are not inherited: a pattern that matches only a superclass's constructor is
    // GB0203, not GB0207.
    check(
        annotation,
        holder,
        spec,
        target,
        "constructors",
        spec.constructors(),
        constructorSignatures(target),
        List.of());
    check(annotation, holder, spec, target, "types", spec.types(), typeNames(target), List.of());
  }

  /**
   * The first attribute of {@code @GlassBoxFor} that is not literal syntax, {@code null} if all
   * are; literal syntax, not merely a compile-time-constant value: GB0205 is about what the
   * pre-compile declaration scan can read, so a reference to a {@code static final} field is
   * rejected even though it resolves to a literal value, the same as the javac plugin's {@code
   * TestCodeChecker}.
   */
  private static @org.jetbrains.annotations.Nullable String nonLiteralAttribute(
      PsiAnnotation annotation) {
    for (com.intellij.psi.PsiNameValuePair attribute :
        annotation.getParameterList().getAttributes()) {
      String name = attribute.getAttributeName() == null ? "value" : attribute.getAttributeName();
      com.intellij.psi.PsiAnnotationMemberValue value = attribute.getValue();
      if (value != null && !literalSyntax(name, value)) {
        return name;
      }
    }
    return null;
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
            TestCodeMessages.format(
                RuleId.GB0204, declarationName(variable), TestCodeMessages.declaredType()),
            ProblemHighlightType.GENERIC_ERROR);
        return null;
      }
      if (!(variable.getType() instanceof PsiClassType classType) || classType.resolve() == null) {
        holder.registerProblem(
            annotation,
            TestCodeMessages.format(
                RuleId.GB0204,
                declarationName(variable),
                TestCodeMessages.notAClassType(variable.getType().getPresentableText())),
            ProblemHighlightType.GENERIC_ERROR);
        return null;
      }
      return openable(classType.resolve(), annotation, holder);
    }
    if (values.get("typeName") instanceof String binary && !binary.isBlank()) {
      PsiClass found =
          JavaPsiFacade.getInstance(annotation.getProject())
              .findClass(binary.replace('$', '.'), annotation.getResolveScope());
      if (found == null) {
        holder.registerProblem(
            annotation,
            TestCodeMessages.format(
                RuleId.GB0204, elementName(annotation), TestCodeMessages.notOnClasspath(binary)),
            ProblemHighlightType.GENERIC_ERROR);
      }
      return found == null ? null : openable(found, annotation, holder);
    }
    if (values.get("type") instanceof PsiClass type) {
      return openable(type, annotation, holder);
    }
    if (values.get("type") instanceof PsiType other) {
      holder.registerProblem(
          annotation,
          TestCodeMessages.format(
              RuleId.GB0204,
              elementName(annotation),
              TestCodeMessages.notAClassType(other.getPresentableText())),
          ProblemHighlightType.GENERIC_ERROR);
      return null;
    }
    holder.registerProblem(
        annotation,
        TestCodeMessages.format(
            RuleId.GB0103, elementName(annotation), TestCodeMessages.needsTarget()),
        ProblemHighlightType.GENERIC_ERROR);
    return null;
  }

  /**
   * The element of a finding: the annotated variable, else the annotated test class, as the javac
   * plugin names them.
   */
  private static String elementName(PsiAnnotation annotation) {
    if (annotation.getOwner() instanceof com.intellij.psi.PsiModifierList modifiers) {
      if (modifiers.getParent() instanceof PsiVariable variable) {
        return declarationName(variable);
      }
      if (modifiers.getParent() instanceof PsiClass type && type.getQualifiedName() != null) {
        return type.getQualifiedName();
      }
    }
    return TestCodeMessages.ANNOTATION;
  }

  /** The variable qualified by its enclosing class, as the javac plugin names it. */
  private static String declarationName(PsiVariable variable) {
    PsiClass owner = com.intellij.psi.util.PsiTreeUtil.getParentOfType(variable, PsiClass.class);
    // The owner is missing only outside any class (a code fragment), which is never test code; kept
    // so such a place gets the plain name instead of throwing.
    String qualified = owner == null ? null : owner.getQualifiedName();
    return qualified == null
        ? String.valueOf(variable.getName())
        : qualified + "." + variable.getName();
  }

  /** The target if {@code @GlassBoxFor} can open it, else {@code null} after reporting GB0204. */
  private static @org.jetbrains.annotations.Nullable PsiClass openable(
      PsiClass type, PsiAnnotation annotation, ProblemsHolder holder) {
    String problem = typeProblem(type);
    if (problem != null) {
      holder.registerProblem(
          annotation,
          TestCodeMessages.format(RuleId.GB0204, elementName(annotation), problem),
          ProblemHighlightType.GENERIC_ERROR);
      return null;
    }
    return type;
  }

  /**
   * Why the build cannot open the type, as its javac plugin and planner tell: a JDK class, a class
   * compiled with the tests or an annotation type. {@code null} if it can.
   */
  private static @org.jetbrains.annotations.Nullable String typeProblem(PsiClass type) {
    String name = type.getQualifiedName();
    if (Openers.isJdkClass(type)) {
      return TestCodeMessages.jdkClass(name);
    }
    if (GlassBoxErrorFilter.isTestCode(type.getContainingFile())) {
      return TestCodeMessages.compiledWithTests(name);
    }
    return type.isAnnotationType() ? TestCodeMessages.annotationType(name) : null;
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
            TestCodeMessages.format(
                RuleId.GB0207,
                elementName(annotation),
                TestCodeMessages.patternMatchesInheritedOnly(
                    attribute, pattern.pattern(), target.getName(), null)),
            ProblemHighlightType.GENERIC_ERROR,
            LocalQuickFix.from(new AddInheritedFix(annotation)));
      } else if (spec.inherited()
          && inherited.stream().anyMatch(name -> pattern.matcher(name).matches())) {
        continue;
      } else {
        holder.registerProblem(
            annotation,
            TestCodeMessages.format(
                RuleId.GB0203,
                elementName(annotation),
                TestCodeMessages.patternMatchesNothing(
                    attribute, pattern.pattern(), target.getName())),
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

  /**
   * The parameter lists the build matches a {@code constructors} pattern against; a class without a
   * constructor of its own has the default one, an interface or an enum none: the build selects no
   * enum constructor.
   */
  private static List<String> constructorSignatures(PsiClass type) {
    if (type.isInterface() || type.isEnum()) {
      return List.of();
    }
    PsiMethod[] constructors = type.getConstructors();
    return constructors.length == 0
        ? List.of("()")
        : Arrays.stream(constructors).map(OpenedMembers::parameterList).toList();
  }

  private static List<String> typeNames(PsiClass type) {
    List<String> names = new ArrayList<>();
    for (PsiClass nested : type.getInnerClasses()) {
      names.add(nested.getName());
    }
    return names;
  }

  static ProblemHighlightType type(Diagnostic diagnostic) {
    return diagnostic.severity() == Severity.ERROR
        ? ProblemHighlightType.GENERIC_ERROR
        : diagnostic.severity() == Severity.WARN
            ? ProblemHighlightType.WARNING
            : ProblemHighlightType.WEAK_WARNING;
  }

  /**
   * GB0110, GB0112, GB0113: adds the attributes the build requires as empty placeholders, at the
   * end of the annotation, and starts a template: the caret in the first placeholder, Tab to the
   * next. There is no reason to suggest; the author writes it.
   */
  static final class AddMissingAttributesFix extends PsiUpdateModCommandAction<PsiAnnotation> {
    private final List<String> attributes;

    AddMissingAttributesFix(PsiAnnotation annotation, List<String> attributes) {
      super(annotation);
      this.attributes = List.copyOf(attributes);
    }

    @Override
    public String getFamilyName() {
      return "Add missing GlassBox attributes";
    }

    @Override
    protected Presentation getPresentation(ActionContext context, PsiAnnotation annotation) {
      return Presentation.of(getFamilyName());
    }

    @Override
    protected void invoke(ActionContext context, PsiAnnotation annotation, ModPsiUpdater updater) {
      var factory = JavaPsiFacade.getElementFactory(annotation.getProject());
      for (String attribute : attributes) {
        annotation.setDeclaredAttributeValue(
            attribute, factory.createExpressionFromText("\"\"", annotation));
      }
      // Looked up once all are added: naming a short-form value replaces its element.
      ModTemplateBuilder template = updater.templateBuilder();
      for (String attribute : attributes) {
        PsiAnnotationMemberValue placeholder = annotation.findDeclaredAttributeValue(attribute);
        // Not reached today: the attribute just set is always found; kept so a PSI change skips the
        // caret placeholder instead of throwing.
        if (placeholder != null) {
          template.field(placeholder, new TextRange(1, 1), attribute, new ConstantNode(""));
        }
      }
    }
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
