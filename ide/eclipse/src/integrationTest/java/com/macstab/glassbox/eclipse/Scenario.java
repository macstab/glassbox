/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IProjectDescription;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.IWorkspaceDescription;
import org.eclipse.core.resources.IncrementalProjectBuilder;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.equinox.app.IApplication;
import org.eclipse.equinox.app.IApplicationContext;
import org.eclipse.jdt.core.IClasspathAttribute;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaModelMarker;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.NodeFinder;
import org.eclipse.jdt.ui.text.java.IInvocationContext;
import org.eclipse.jdt.ui.text.java.IJavaCompletionProposal;
import org.eclipse.jdt.ui.text.java.IProblemLocation;
import org.eclipse.jdt.ui.text.java.correction.ChangeCorrectionProposal;
import org.eclipse.ltk.core.refactoring.Change;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.macstab.glassbox.jdt.fixes.GlassBoxProjects;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;
import com.macstab.glassbox.rules.AgentJars;
import com.macstab.glassbox.rules.Policy;

/**
 * The plugin in a running Eclipse: a workspace with a Java project of main and test sources and a
 * library, built by the Eclipse compiler with the GlassBox agent; the quick fixes and the quick
 * assist are applied as Eclipse applies them, and the project builds without errors afterwards.
 *
 * <p>Writes {@code OK} or the failure to the file named by {@code glassbox.it.result}.
 */
public final class Scenario implements IApplication {

  private static final NullProgressMonitor MONITOR = new NullProgressMonitor();

  /** Creates the application; Eclipse instantiates it. */
  public Scenario() {}

  @Override
  public Object start(IApplicationContext context) throws Exception {
    Path result = Path.of(System.getProperty("glassbox.it.result"));
    try {
      run();
      Files.writeString(result, "OK");
    } catch (Throwable e) {
      StringWriter trace = new StringWriter();
      e.printStackTrace(new PrintWriter(trace));
      Files.writeString(result, trace.toString());
    }
    stopFrameworkAfterwards();
    return IApplication.EXIT_OK;
  }

  @Override
  public void stop() {}

  /**
   * Started without a launcher, Equinox keeps running after the application; stopping the system
   * bundle once the application returned ends the JVM.
   */
  private static void stopFrameworkAfterwards() {
    Bundle system = FrameworkUtil.getBundle(Scenario.class).getBundleContext().getBundle(0);
    Thread stopper =
        new Thread(
            () -> {
              try {
                Thread.sleep(1000);
                system.stop();
              } catch (Exception e) {
                Runtime.getRuntime().halt(1);
              }
            },
            "glassbox-it-stop");
    stopper.setDaemon(true);
    stopper.start();
  }

  private void run() throws Exception {
    check(AgentSetup.agentRuns(), "the agent runs");
    check(
        AgentSetup.runningAgent() != null
            && !AgentSetup.runningAgent().equals("true")
            && !AgentSetup.runningAgent().equals(AgentJars.UNKNOWN),
        "the agent publishes the version of its jar: " + AgentSetup.runningAgent());
    check(!AgentSetup.declined(), "the agent is not declined yet");
    AgentSetup.decline();
    check(AgentSetup.declined(), "the choice not to be asked again is kept");
    InstanceScope.INSTANCE.getNode("com.macstab.glassbox.eclipse").remove("agentDeclined");

    IWorkspace workspace = ResourcesPlugin.getWorkspace();
    IWorkspaceDescription description = workspace.getDescription();
    description.setAutoBuilding(false);
    workspace.setDescription(description);

    IProject project = workspace.getRoot().getProject("demo");
    project.create(MONITOR);
    project.open(MONITOR);
    IProjectDescription natures = project.getDescription();
    natures.setNatureIds(new String[] {JavaCore.NATURE_ID});
    project.setDescription(natures, MONITOR);
    IJavaProject java = JavaCore.create(project);
    java.setOptions(compliance());
    java.setRawClasspath(classpath(project), project.getFullPath().append("bin"), MONITOR);

    IFile calc =
        write(
            project,
            "src/main/java/com/acme/Calc.java",
            """
            package com.acme;

            public class Calc {
              private int state;

              public int state() {
                return state;
              }
            }
            """);
    IFile main =
        write(
            project,
            "src/main/java/com/acme/Main.java",
            """
            package com.acme;

            class Main {
              int peek(com.acme.sdk.Client client) {
                return 0;
              }
            }
            """);
    IFile calcTest =
        write(
            project,
            "src/test/java/com/acme/other/CalcTest.java",
            """
            package com.acme.other;

            import com.acme.Calc;

            class CalcTest {
              int read(Calc calc) {
                return calc.state;
              }
            }
            """);
    IFile clientTest =
        write(
            project,
            "src/test/java/com/acme/ClientTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class ClientTest {
              Client client = new Client();

              void use() {
                client.reset();
              }
            }
            """);
    IFile reflectionTest =
        write(
            project,
            "src/test/java/com/acme/ReflectionTest.java",
            """
            package com.acme;

            import java.lang.reflect.Field;

            class ReflectionTest {
              int read(Calc calc) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                return field.getInt(calc);
              }
            }
            """);

    build(project);
    check(problems(main).isEmpty(), "the main code compiles: " + problems(main));
    check(
        problems(calcTest).contains(IProblem.NotVisibleField),
        "the private field is not visible yet: " + problems(calcTest));
    check(
        problems(clientTest).contains(IProblem.NotVisibleMethod),
        "the private library method is not visible yet: " + problems(clientTest));

    // The main code gets no GlassBox fixes.
    check(
        !new GlassBoxQuickFixProcessor()
            .hasCorrections(JavaCore.createCompilationUnitFrom(main), IProblem.NotVisibleField),
        "no fixes outside test sources");

    // Quick fix on main code: @GlassBox on the field.
    apply(fixFor(calcTest, IProblem.NotVisibleField), "Open 'Calc.state' for tests with @GlassBox");
    check(
        read(calc).contains("import com.macstab.glassbox.GlassBox;")
            && read(calc).contains("@GlassBox(\"\") private int state;"),
        "Calc is annotated:\n" + read(calc));

    // Quick fix on a library: @GlassBoxFor on the field the member is reached through.
    apply(
        fixFor(clientTest, IProblem.NotVisibleMethod),
        "Open 'Client.reset()' for this test class with @GlassBoxFor");
    check(
        read(clientTest).contains("@GlassBoxFor(methods = \"reset\", reason = \"\") Client client"),
        "ClientTest declares the access:\n" + read(clientTest));

    // Quick assist: reflection becomes plain Java.
    ICompilationUnit unit = JavaCore.createCompilationUnitFrom(reflectionTest);
    int offset = unit.getSource().indexOf("getInt");
    IJavaCompletionProposal[] assists =
        new GlassBoxQuickAssistProcessor()
            .getAssists(context(unit, offset, 0), new IProblemLocation[0]);
    check(assists.length == 1, "one assist on the reflective read: " + assists.length);
    apply(assists, null);
    String rewritten = read(reflectionTest);
    check(
        rewritten.contains("return calc.state;") && !rewritten.contains("getDeclaredField"),
        "the reflection is rewritten:\n" + rewritten);

    // With the agent the opened members compile in the tests.
    build(project);
    for (IFile file : List.of(calc, main, calcTest, clientTest, reflectionTest)) {
      check(problems(file).isEmpty(), file.getName() + " compiles: " + messages(file));
    }

    // Completion offers opened members, as for any visible member.
    IFile completionTest =
        write(
            project,
            "src/test/java/com/acme/other/CompletionTest.java",
            """
            package com.acme.other;

            class CompletionTest {
              int read(com.acme.Calc calc) {
                return calc.sta;
              }
            }
            """);
    List<String> proposals = complete(completionTest, "calc.sta");
    check(proposals.contains("state"), "completion offers the opened field: " + proposals);
    IFile mainCompletion =
        write(
            project,
            "src/main/java/com/acme/peek/Peek.java",
            """
            package com.acme.peek;

            class Peek {
              int read(com.acme.Calc calc) {
                return calc.sta;
              }
            }
            """);
    List<String> mainProposals = complete(mainCompletion, "calc.sta");
    check(!mainProposals.contains("state"), "main code is not offered it: " + mainProposals);

    // Declaration problems appear while typing, as the compiler's own problems do.
    IFile badDeclaration =
        write(
            project,
            "src/test/java/com/acme/BadTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;
            import com.macstab.glassbox.api.GlassBoxFor;

            class BadTest {
              @GlassBoxFor(methods = "missing") Client client;
            }
            """);
    List<String> reconciled = reconcile(badDeclaration);
    check(
        reconciled.stream()
            .anyMatch(
                m -> m.startsWith("[GB0203] com.acme.BadTest.client: methods pattern \"missing\"")),
        "the declaration problem is reported while typing: " + reconciled);
    // Quick assists on a declaration: the attributes that lack, the optional audit, and no audit in
    // test code.
    IFile assisted =
        write(
            project,
            "src/main/java/com/acme/assist/Attributes.java",
            """
            package com.acme.assist;

            import com.macstab.glassbox.GlassBox;

            class Attributes {
              @GlassBox private int bare;
              @GlassBox("why") private int plain;
            }
            """);
    List<String> bareAssists = assists(assisted, "@GlassBox private");
    check(
        bareAssists.equals(List.of("Add missing GlassBox attributes", "Add @GlassBoxAudit")),
        "the bare declaration offers the attributes and the audit: " + bareAssists);
    apply(
        assist(assisted, "@GlassBox private", "Add missing GlassBox attributes"),
        "Add missing GlassBox attributes");
    check(
        read(assisted).contains("@GlassBox(\"\") private int bare;"),
        "the missing reason is added:\n" + read(assisted));
    List<String> plainAssists = assists(assisted, "@GlassBox(\"why\")");
    check(
        plainAssists.equals(List.of("Add @GlassBoxAudit")),
        "a complete declaration offers only the audit: " + plainAssists);
    apply(assist(assisted, "@GlassBox(\"why\")", "Add @GlassBoxAudit"), "Add @GlassBoxAudit");
    check(
        read(assisted).contains("import com.macstab.glassbox.GlassBoxAudit;")
            && read(assisted)
                .contains(
                    "@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"\") @GlassBox(\"why\")"
                        + " private int plain;"),
        "the audit is added:\n" + read(assisted));
    check(
        assists(assisted, "@GlassBoxAudit(risk").isEmpty(),
        "an element with an audit is offered none: " + assists(assisted, "@GlassBoxAudit(risk"));
    IFile inTest =
        write(
            project,
            "src/test/java/com/acme/assist/InTest.java",
            """
            package com.acme.assist;

            import com.macstab.glassbox.GlassBox;

            class InTest {
              @GlassBox("why") private int state;
            }
            """);
    check(
        assists(inTest, "@GlassBox(\"why\")").isEmpty(),
        "test code is offered no audit: " + assists(inTest, "@GlassBox(\"why\")"));
    // Find References from the opened field reaches its use in a test, as an exact match.
    List<String> references = references(calc, "state;");
    check(
        references.contains("CalcTest.java:exact"),
        "find references reaches the test: " + references);

    // Like IntelliJ's gutter icon: an info mark on the opened field of the main code.
    List<String> marks = reconcile(calc);
    check(marks.contains("Opened for tests by @GlassBox"), "the opened field is marked: " + marks);

    // Like JDT's "N references": the line above the opened field, with its uses in tests; the
    // same computation the code mining provider runs in the editor, on a plain document here.
    ICompilationUnit calcUnit = JavaCore.createCompilationUnitFrom(calc);
    String calcSource = calcUnit.getSource();
    org.eclipse.jface.text.Document calcDocument = new org.eclipse.jface.text.Document(calcSource);
    List<OpenedCodeMinings.Entry> minings =
        OpenedCodeMinings.minings(calcUnit, calcDocument, MONITOR);
    List<String> labels = minings.stream().map(OpenedCodeMinings.Entry::label).toList();
    check(
        labels.equals(List.of("Opened for tests by @GlassBox · 2 uses in tests")),
        "the code mining counts the uses in CalcTest and the rewritten ReflectionTest: " + labels);
    check(
        minings.get(0).line()
            == calcDocument.getLineOfOffset(
                calcSource.indexOf("@GlassBox(\"\") private int state")),
        "the code mining sits above the field: " + minings.get(0).line());
    var provider =
        Arrays.stream(
                org.eclipse.core.runtime.Platform.getExtensionRegistry()
                    .getConfigurationElementsFor(
                        "org.eclipse.ui.workbench.texteditor.codeMiningProviders"))
            .filter(e -> "com.macstab.glassbox.eclipse.opened".equals(e.getAttribute("id")))
            .findFirst();
    check(provider.isPresent(), "the code mining provider is registered");
    check(
        provider.get().createExecutableExtension("class")
            instanceof org.eclipse.jface.text.codemining.ICodeMiningProvider,
        "the code mining provider is created by the platform");

    opensTheCountedUsesInTheSearchView(project, calc, minings.get(0));

    // GlassBox: Find Reflection Usages: a marker on each reflective access in test code, whose
    // resolution is the rewrite; the quick assist leaves the place to it.
    IFile again =
        write(
            project,
            "src/test/java/com/acme/AgainTest.java",
            """
            package com.acme;

            import java.lang.reflect.Field;

            class AgainTest {
              int read(Calc calc) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                return field.getInt(calc);
              }
            }
            """);
    check(ReflectionMarkers.find(MONITOR) == 1, "one reflective access in the test code");
    IMarker[] found = again.findMarkers(ReflectionMarkers.TYPE, false, IResource.DEPTH_ZERO);
    String againSource = read(again);
    check(
        found.length == 1
            && found[0].getAttribute(IMarker.CHAR_START, -1)
                == againSource.indexOf("Calc.class.getDeclaredField")
            && found[0].getAttribute(IMarker.LINE_NUMBER, -1) == 7
            && found[0]
                .getAttribute(IMarker.MESSAGE, "")
                .equals(
                    "Reflective access to 'Calc.state'; GlassBox turns it into plain Java that the"
                        + " compiler checks"),
        "the marker sits on the lookup: " + Arrays.toString(found));
    ICompilationUnit againUnit = JavaCore.createCompilationUnitFrom(again);
    check(
        new GlassBoxQuickAssistProcessor()
                .getAssists(
                    context(againUnit, againSource.indexOf("getDeclaredField"), 0),
                    new IProblemLocation[0])
                .length
            == 0,
        "no second, identical proposal next to the marker's resolution");
    var resolutions = new ReflectionResolutions().getResolutions(found[0]);
    check(
        resolutions.length == 1
            && resolutions[0]
                .getLabel()
                .equals("Replace reflection with direct access to 'Calc.state' (GlassBox)"),
        "the marker's resolution is the rewrite: " + Arrays.toString(resolutions));
    resolutions[0].run(found[0]);
    check(
        read(again).contains("return calc.state;") && !read(again).contains("getDeclaredField"),
        "the resolution rewrites the reflection:\n" + read(again));
    check(!found[0].exists(), "the resolved marker is gone");
    check(ReflectionMarkers.find(MONITOR) == 0, "no reflective access left");

    // Resolving one of two usages of a file keeps the markers of the other true, though the file
    // is not open: its offset moved with the rewrite, and its own resolution still finds it.
    IFile twice =
        write(
            project,
            "src/test/java/com/acme/TwiceTest.java",
            """
            package com.acme;

            import java.lang.reflect.Field;

            class TwiceTest {
              int first(Calc calc) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                return field.getInt(calc);
              }

              int second(Calc calc) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                return field.getInt(calc);
              }
            }
            """);
    check(ReflectionMarkers.find(MONITOR) == 2, "two reflective accesses in one file");
    IMarker[] pair = twice.findMarkers(ReflectionMarkers.TYPE, false, IResource.DEPTH_ZERO);
    Arrays.sort(pair, Comparator.comparingInt(m -> m.getAttribute(IMarker.CHAR_START, -1)));
    new ReflectionResolutions().getResolutions(pair[0])[0].run(pair[0]);
    IMarker[] left = twice.findMarkers(ReflectionMarkers.TYPE, false, IResource.DEPTH_ZERO);
    check(
        left.length == 1
            && left[0].getAttribute(IMarker.CHAR_START, -1)
                == read(twice).indexOf("Calc.class.getDeclaredField"),
        "the other marker follows the rewrite: " + Arrays.toString(left));
    var next = new ReflectionResolutions().getResolutions(left[0]);
    check(next.length == 1, "the other marker still offers its rewrite: " + next.length);
    next[0].run(left[0]);
    check(
        read(twice).contains("return calc.state;")
            && !read(twice).contains("getDeclaredField")
            && twice.findMarkers(ReflectionMarkers.TYPE, false, IResource.DEPTH_ZERO).length == 0,
        "both usages are rewritten:\n" + read(twice));

    // A search that is cancelled stops with the platform's cancellation, not with a half result.
    NullProgressMonitor cancelled = new NullProgressMonitor();
    cancelled.setCanceled(true);
    try {
      ReflectionMarkers.find(cancelled);
      throw new AssertionError("a cancelled search stops");
    } catch (OperationCanceledException expected) {
      // As intended.
    }

    // A marker covers a place only in a unit that is there; a marker on a file that is no Java
    // unit has no rewrite to offer.
    ICompilationUnit ghost =
        JavaCore.createCompilationUnitFrom(project.getFile("src/test/java/com/acme/Ghost.java"));
    check(!ReflectionMarkers.covers(ghost, 0), "a unit that does not exist is covered by nothing");
    IFile notes = write(project, "notes.txt", "reflection");
    IMarker onNotes = notes.createMarker(ReflectionMarkers.TYPE);
    ReflectionResolutions generator = new ReflectionResolutions();
    check(generator.hasResolutions(onNotes), "every marker of the search is offered resolutions");
    check(
        generator.getResolutions(onNotes).length == 0,
        "a marker on a file that is no Java unit has no resolution");

    // What the advice on JUnit runs asks of a project: GlassBox's annotations on its classpath.
    check(GlassBoxProjects.usesGlassBox(java), "the demo project uses GlassBox");
    IJavaProject bareJava = javaProject(workspace, "bare");
    bareJava.setRawClasspath(
        new IClasspathEntry[] {
          JavaCore.newLibraryEntry(
              IPath.fromOSString(System.getProperty("java.home") + "/lib/jrt-fs.jar"), null, null)
        },
        bareJava.getProject().getFullPath().append("bin"),
        MONITOR);
    check(!GlassBoxProjects.usesGlassBox(bareJava), "a project without the annotations does not");
    // The documented setup for @GlassBoxFor has only glassbox-api; the jar's name does not matter.
    IJavaProject apiOnly = javaProject(workspace, "apionly");
    Path apiJar =
        Stream.of(System.getProperty("glassbox.it.libraries").split(File.pathSeparator))
            .filter(jar -> Path.of(jar).getFileName().toString().startsWith("glassbox-api"))
            .map(Path::of)
            .findFirst()
            .orElseThrow();
    Path renamedApi = Files.copy(apiJar, Files.createTempDirectory("api").resolve("shaded.jar"));
    apiOnly.setRawClasspath(
        new IClasspathEntry[] {
          JavaCore.newLibraryEntry(IPath.fromOSString(renamedApi.toString()), null, null)
        },
        apiOnly.getProject().getFullPath().append("bin"),
        MONITOR);
    check(GlassBoxProjects.usesGlassBox(apiOnly), "a project with only the api jar uses GlassBox");
    // A project that builds the annotation itself has it as source, not as an entry of a jar.
    IJavaProject ownApi = javaProject(workspace, "ownapi");
    ownApi.setRawClasspath(
        new IClasspathEntry[] {
          JavaCore.newSourceEntry(ownApi.getProject().getFullPath().append("src"))
        },
        ownApi.getProject().getFullPath().append("bin"),
        MONITOR);
    write(
        ownApi.getProject(),
        "src/com/macstab/glassbox/api/GlassBoxFor.java",
        "package com.macstab.glassbox.api; public @interface GlassBoxFor {}");
    check(GlassBoxProjects.usesGlassBox(ownApi), "a project with the api as source uses GlassBox");
    check(!GlassBoxProjects.usesGlassBox(null), "a launch without a project does not");
    check(
        !GlassBoxProjects.usesGlassBox(JavaCore.create(workspace.getRoot().getProject("ghost"))),
        "a project that does not exist does not");

    // A project without GlassBox gets neither fixes nor reflection rewrites: they would only be
    // noise there, and the annotation would not resolve.
    IJavaProject plain = javaProject(workspace, "plain");
    IPath plainRoot = plain.getProject().getFullPath();
    IClasspathAttribute testAttribute =
        JavaCore.newClasspathAttribute(IClasspathAttribute.TEST, "true");
    plain.setRawClasspath(
        new IClasspathEntry[] {
          JavaCore.newSourceEntry(plainRoot.append("src/main/java")),
          JavaCore.newSourceEntry(
              plainRoot.append("src/test/java"),
              new IPath[0],
              new IPath[0],
              plainRoot.append("bin-test"),
              new IClasspathAttribute[] {testAttribute}),
          JavaCore.newLibraryEntry(
              IPath.fromOSString(System.getProperty("java.home") + "/lib/jrt-fs.jar"), null, null)
        },
        plainRoot.append("bin"),
        MONITOR);
    write(
        plain.getProject(),
        "src/main/java/com/acme/Calc.java",
        "package com.acme;\npublic class Calc { private int state; }\n");
    IFile plainTest =
        write(
            plain.getProject(),
            "src/test/java/com/acme/PlainTest.java",
            """
            package com.acme;

            import java.lang.reflect.Field;

            class PlainTest {
              int read(Calc calc) throws Exception {
                int direct = calc.state;
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                return field.getInt(calc);
              }
            }
            """);
    build(plain.getProject());
    ICompilationUnit plainUnit = JavaCore.createCompilationUnitFrom(plainTest);
    check(
        problems(plainTest).contains(IProblem.NotVisibleField),
        "the private field is not visible: " + problems(plainTest));
    check(
        !new GlassBoxQuickFixProcessor().hasCorrections(plainUnit, IProblem.NotVisibleField),
        "no fix for a project without GlassBox");
    check(
        assistsAt(plainTest, "getInt").length == 0,
        "no reflection rewrite for a project without GlassBox: " + assists(plainTest, "getInt"));

    // The project's policy is the one the build wrote near the project directory; before the
    // first build it is the default.
    check(
        new JavaModelProject(bareJava).policy().equals(Policy.defaults()),
        "a project without a build has the default policy");
    IJavaProject policed = javaProject(workspace, "policed");
    Path policedDir = Path.of(policed.getProject().getLocation().toOSString());
    String testRoot = policedDir.resolve("src/test/java").toString().replace('\\', '/');
    Path policyFile = policedDir.resolve("build/glassbox/policy.json");
    Files.createDirectories(policyFile.getParent());
    Files.writeString(policyFile, "{\"testSourceRoots\": [\"" + testRoot + "\"]}");
    check(
        new JavaModelProject(policed).policy().testSourceRoots().equals(List.of(testRoot)),
        "the policy of the build is read: " + new JavaModelProject(policed).policy());

    quickFixesOutsideGlassBoxTests(calc, plainTest);
    ICompilationUnit mainGhost =
        JavaCore.createCompilationUnitFrom(project.getFile("src/main/java/com/acme/Ghost.java"));
    check(
        new GlassBoxQuickAssistProcessor()
                .getAssists(context(mainGhost, 0, 0), new IProblemLocation[0])
                .length
            == 0,
        "a unit whose source cannot be read gets no assist");
    check(
        ReflectionMarkers.find(MONITOR) == 0 && read(plainTest).contains("getDeclaredField"),
        "the test code of a project without GlassBox is not searched");
    reflectionResolutionEdges(project, notes);
    placeholders(project);
    findReflectionUsagesHandler(project);
    agentSetup();

    workspace.save(true, MONITOR);
  }

  /** The quick fix offers nothing in main code, nor in the tests of a project without GlassBox. */
  private static void quickFixesOutsideGlassBoxTests(IFile main, IFile plainTest) throws Exception {
    GlassBoxQuickFixProcessor processor = new GlassBoxQuickFixProcessor();
    ICompilationUnit mainUnit = JavaCore.createCompilationUnitFrom(main);
    int field = read(main).indexOf("state");
    check(
        processor.getCorrections(
                    context(mainUnit, field, 5),
                    new IProblemLocation[] {location(IProblem.NotVisibleField, field, 5)})
                .length
            == 0,
        "no correction in main code");
    ICompilationUnit plainUnit = JavaCore.createCompilationUnitFrom(plainTest);
    int access = read(plainTest).indexOf("calc.state");
    check(
        processor.getCorrections(
                    context(plainUnit, access, 10),
                    new IProblemLocation[] {location(IProblem.NotVisibleField, access, 10)})
                .length
            == 0,
        "no correction in a project without GlassBox");
  }

  /**
   * A resolution run on a marker it cannot rewrite drops or renews the marker instead; a label that
   * no longer matches the code, and a file deleted since, change nothing.
   */
  private static void reflectionResolutionEdges(IProject project, IFile notes) throws Exception {
    String message =
        "Reflective access to 'Calc.state'; GlassBox turns it into plain Java that the compiler"
            + " checks";
    ReflectionResolutions generator = new ReflectionResolutions();
    IMarker onNotes = notes.createMarker(ReflectionMarkers.TYPE);
    onNotes.setAttribute(IMarker.MESSAGE, message);
    check(
        generator.getResolutions(onNotes).length == 0,
        "a usage's marker on a file that is no Java unit has no resolution");

    IFile usage =
        write(
            project,
            "src/test/java/com/acme/EdgeTest.java",
            """
            package com.acme;

            import java.lang.reflect.Field;

            class EdgeTest {
              int read(Calc calc) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                return field.getInt(calc);
              }
            }
            """);
    check(ReflectionMarkers.find(MONITOR) == 1, "one reflective access in EdgeTest");
    IMarker marker = usage.findMarkers(ReflectionMarkers.TYPE, false, IResource.DEPTH_ZERO)[0];
    var rewrite = generator.getResolutions(marker)[0];

    IMarker stray = notes.createMarker(ReflectionMarkers.TYPE);
    rewrite.run(stray);
    check(!stray.exists(), "a marker on a file that is no Java unit is dropped");
    IMarker onProject = project.createMarker(ReflectionMarkers.TYPE);
    rewrite.run(onProject);
    check(!onProject.exists(), "a marker on a project is dropped");

    IMarker other = usage.createMarker(ReflectionMarkers.TYPE);
    other.setAttribute(IMarker.MESSAGE, message.replace("Calc.state", "Calc.other"));
    other.setAttribute(IMarker.CHAR_START, marker.getAttribute(IMarker.CHAR_START, -1));
    generator.getResolutions(other)[0].run(marker);
    IMarker[] renewed = usage.findMarkers(ReflectionMarkers.TYPE, false, IResource.DEPTH_ZERO);
    check(
        read(usage).contains("getDeclaredField")
            && renewed.length == 1
            && renewed[0].getAttribute(IMarker.CHAR_START, -1)
                == read(usage).indexOf("Calc.class.getDeclaredField"),
        "a label the code no longer offers rewrites nothing; the markers are renewed: "
            + Arrays.toString(renewed));

    IMarker gone = renewed[0];
    usage.delete(true, MONITOR);
    rewrite.run(gone);
    check(!usage.exists(), "a resolution of a deleted file writes nothing");
  }

  /**
   * Applied in an editor, a fix with empty values enters linked mode on them; without an editor on
   * the document, or if the document no longer holds them, the values are there all the same.
   */
  private static void placeholders(IProject project) throws Exception {
    Proposals.PlaceholderProposal noEditor = placeholder(project, "NoEditor");
    org.eclipse.jface.text.Document document = new org.eclipse.jface.text.Document();
    noEditor.performChange(null, document);
    String applied = read(project.getFile(placeholderPath("NoEditor")));
    check(
        applied.contains("@GlassBox(\"\") private int bare;")
            && noEditor.getSelection(document).x == applied.indexOf("(\"\")") + 2,
        "the caret goes into the empty reason:\n" + applied);

    placeholder(project, "NoViewer").performChange(editor(null), document);
    placeholder(project, "OtherDocument")
        .performChange(editor(viewer(new org.eclipse.jface.text.Document())), document);
    placeholder(project, "OutOfRange").performChange(editor(viewer(document)), document);
    for (String name : List.of("NoViewer", "OtherDocument", "OutOfRange")) {
      check(
          read(project.getFile(placeholderPath(name)))
              .contains("@GlassBox(\"\") private int bare;"),
          name + " gets the reason");
    }
  }

  private static String placeholderPath(String name) {
    return "src/main/java/com/acme/placeholder/" + name + ".java";
  }

  /** "Add missing GlassBox attributes" on a bare declaration of a new unit {@code name}. */
  private static Proposals.PlaceholderProposal placeholder(IProject project, String name)
      throws Exception {
    IFile file =
        write(
            project,
            placeholderPath(name),
            "package com.acme.placeholder;\n\nimport com.macstab.glassbox.GlassBox;\n\nclass "
                + name
                + " {\n  @GlassBox private int bare;\n}\n");
    IJavaCompletionProposal[] proposals =
        assist(file, "@GlassBox private", "Add missing GlassBox attributes");
    check(
        proposals.length == 1 && proposals[0] instanceof Proposals.PlaceholderProposal,
        "a proposal with a placeholder: " + Arrays.toString(proposals));
    return (Proposals.PlaceholderProposal) proposals[0];
  }

  /** An editor whose text operation target is {@code viewer}, without any other adapter. */
  private static org.eclipse.ui.IEditorPart editor(org.eclipse.jface.text.ITextViewer viewer) {
    return (org.eclipse.ui.IEditorPart)
        Proxy.newProxyInstance(
            Scenario.class.getClassLoader(),
            new Class<?>[] {org.eclipse.ui.IEditorPart.class},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "getAdapter" ->
                      args[0] == org.eclipse.jface.text.ITextOperationTarget.class ? viewer : null;
                  default -> throw new UnsupportedOperationException(method.getName());
                });
  }

  /** A text viewer of {@code document}; nothing else of it is used before linked mode. */
  private static org.eclipse.jface.text.ITextViewer viewer(
      org.eclipse.jface.text.IDocument document) {
    return (org.eclipse.jface.text.ITextViewer)
        Proxy.newProxyInstance(
            Scenario.class.getClassLoader(),
            new Class<?>[] {
              org.eclipse.jface.text.ITextViewer.class,
              org.eclipse.jface.text.ITextOperationTarget.class
            },
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "getDocument" -> document;
                  default -> throw new UnsupportedOperationException(method.getName());
                });
  }

  /** The command marks the reflection of the workspace's test code in a job of its own. */
  private static void findReflectionUsagesHandler(IProject project) throws Exception {
    IFile usage =
        write(
            project,
            "src/test/java/com/acme/HandlerTest.java",
            """
            package com.acme;

            import java.lang.reflect.Field;

            class HandlerTest {
              int read(Calc calc) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                return field.getInt(calc);
              }
            }
            """);
    check(
        new FindReflectionUsagesHandler().execute(new org.eclipse.core.commands.ExecutionEvent())
            == null,
        "the command returns at once");
    long deadline = System.currentTimeMillis() + 60_000;
    while (usage.findMarkers(ReflectionMarkers.TYPE, false, IResource.DEPTH_ZERO).length == 0) {
      check(System.currentTimeMillis() < deadline, "the job marks HandlerTest");
      Thread.sleep(50);
    }
    usage.delete(true, MONITOR);
  }

  /**
   * The startup with the plugin's agent jar: nothing to do while the right agent runs; otherwise
   * the question for a writable ini file, or the notice for a missing one, once.
   */
  private static void agentSetup() throws Exception {
    String hooks = "com.macstab.glassbox.jdt.hooks";
    String running = System.getProperty(hooks);
    String launcherProperty = System.getProperty("eclipse.launcher");
    String home = System.getProperty("user.home");
    var preferences = InstanceScope.INSTANCE.getNode("com.macstab.glassbox.eclipse");
    Path tmp = Files.createTempDirectory("agent-setup");
    try {
      Path bundled = AgentSetup.bundledAgent();
      check(bundled != null && Files.isRegularFile(bundled), "the plugin's agent jar: " + bundled);
      System.setProperty("user.home", tmp.resolve("home").toString());
      Path stable =
          tmp.resolve("home/.glassbox/agents")
              .resolve(
                  "glassbox-jdt-agent-"
                      + org.eclipse.core.runtime.Platform.getBundle("com.macstab.glassbox.eclipse")
                          .getVersion()
                      + ".jar");
      List<String> asked = new ArrayList<>();
      AgentSetup.Question question =
          (ini, agent, update) -> asked.add(ini.getFileName() + " " + agent + " " + update);

      System.clearProperty("eclipse.launcher");
      new AgentSetup().earlyStartup();
      check(
          !Files.exists(tmp.resolve("home")) && preferences.get("manualNoticeFor", null) == null,
          "the agent of the plugin runs: nothing to do");

      Path withIni = Files.createDirectories(tmp.resolve("withIni"));
      Path ini = Files.writeString(withIni.resolve("eclipse.ini"), "-vmargs\n");
      System.setProperty("eclipse.launcher", withIni.resolve("eclipse").toString());
      new AgentSetup().earlyStartup();
      AgentSetup.setUp(bundled, withIni.resolve("eclipse"), question);
      check(
          asked.isEmpty() && !Files.exists(stable) && Files.readString(ini).equals("-vmargs\n"),
          "the right agent runs: nothing to ask");

      System.setProperty(hooks, "true");
      AgentSetup.setUp(bundled, withIni.resolve("eclipse"), question);
      System.clearProperty(hooks);
      AgentSetup.setUp(bundled, withIni.resolve("eclipse"), question);
      check(
          asked.equals(
                  List.of("eclipse.ini " + stable + " true", "eclipse.ini " + stable + " false"))
              && Files.isRegularFile(stable),
          "an older agent is offered an update, a missing one the add: " + asked);

      Files.writeString(ini, "-vmargs\n-javaagent:" + stable + "\n");
      AgentSetup.setUp(bundled, withIni.resolve("eclipse"), question);
      check(asked.size() == 2, "an ini that names the agent already needs only a restart");

      Path noIni = Files.createDirectories(tmp.resolve("noIni"));
      AgentSetup.setUp(bundled, noIni.resolve("eclipse"), question);
      String key = AgentSetup.noticeKey(AgentJars.Action.ADD, AgentJars.version(bundled));
      check(
          asked.size() == 2 && key.equals(preferences.get("manualNoticeFor", null)),
          "without an ini file the notice is shown and remembered: "
              + preferences.get("manualNoticeFor", null));
      AgentSetup.setUp(bundled, noIni.resolve("eclipse"), question);
      check(key.equals(preferences.get("manualNoticeFor", null)), "the notice is shown once");

      // A preference store that cannot be written keeps the choice for this session. Windows
      // cannot make a folder read-only, so only Linux and macOS check it.
      if (!org.eclipse.core.runtime.Platform.OS_WIN32.equals(
          org.eclipse.core.runtime.Platform.getOS())) {
        Path store = preferenceStore();
        check(store.toFile().setWritable(false) || !store.toFile().canWrite(), "a read-only store");
        try {
          System.setProperty(hooks, "true");
          AgentSetup.setUp(bundled, noIni.resolve("eclipse"), question);
          System.clearProperty(hooks);
          String update = AgentSetup.noticeKey(AgentJars.Action.UPDATE, AgentJars.version(bundled));
          check(
              update.equals(preferences.get("manualNoticeFor", null)),
              "a plugin update that turns the add into an update shows the notice again: "
                  + preferences.get("manualNoticeFor", null));
          AgentSetup.decline();
          check(AgentSetup.declined(), "the choice holds though it cannot be saved");
        } finally {
          store.toFile().setWritable(true);
          preferences.remove("agentDeclined");
        }
      }

      Path file = Files.writeString(tmp.resolve("home-is-a-file"), "");
      System.setProperty("user.home", file.toString());
      Files.writeString(ini, "-vmargs\n");
      AgentSetup.setUp(bundled, withIni.resolve("eclipse"), question);
      check(asked.size() == 2, "an agent that cannot be copied is not offered");

      int[] restarts = {0};
      AgentSetup.answer(0, tmp.resolve("missing.ini"), stable, () -> restarts[0]++);
      check(restarts[0] == 0 && !AgentSetup.declined(), "a failed install does not restart");
      AgentSetup.answer(2, ini, stable, () -> restarts[0]++);
      check(
          restarts[0] == 0 && AgentSetup.declined() && Files.readString(ini).equals("-vmargs\n"),
          "Don't Ask Again is remembered and changes no ini");
    } finally {
      restore(hooks, running);
      restore("eclipse.launcher", launcherProperty);
      restore("user.home", home);
      preferences.remove("agentDeclined");
      preferences.remove("manualNoticeFor");
    }
  }

  /** The directory of the workspace's preference files, once one of the plugin is there. */
  private static Path preferenceStore() throws Exception {
    Path metadata =
        Path.of(ResourcesPlugin.getWorkspace().getRoot().getLocation().toOSString(), ".metadata");
    try (Stream<Path> files = Files.walk(metadata)) {
      return files
          .filter(f -> f.getFileName().toString().equals("com.macstab.glassbox.eclipse.prefs"))
          .findFirst()
          .orElseThrow()
          .getParent();
    }
  }

  private static void restore(String key, String value) {
    if (value == null) {
      System.clearProperty(key);
    } else {
      System.setProperty(key, value);
    }
  }

  /** A Java project of the workspace, with the Java nature and no classpath of its own yet. */
  private static IJavaProject javaProject(IWorkspace workspace, String name) throws Exception {
    IProject project = workspace.getRoot().getProject(name);
    project.create(MONITOR);
    project.open(MONITOR);
    IProjectDescription description = project.getDescription();
    description.setNatureIds(new String[] {JavaCore.NATURE_ID});
    project.setDescription(description, MONITOR);
    return JavaCore.create(project);
  }

  /** The references to the element at a marker, as Find References lists them. */
  private static List<String> references(IFile file, String marker) throws Exception {
    ICompilationUnit unit = JavaCore.createCompilationUnitFrom(file);
    org.eclipse.jdt.core.IJavaElement element =
        unit.codeSelect(unit.getSource().indexOf(marker), 0)[0];
    List<String> result = new ArrayList<>();
    new org.eclipse.jdt.core.search.SearchEngine()
        .search(
            org.eclipse.jdt.core.search.SearchPattern.createPattern(
                element, org.eclipse.jdt.core.search.IJavaSearchConstants.REFERENCES),
            new org.eclipse.jdt.core.search.SearchParticipant[] {
              org.eclipse.jdt.core.search.SearchEngine.getDefaultSearchParticipant()
            },
            org.eclipse.jdt.core.search.SearchEngine.createWorkspaceScope(),
            new org.eclipse.jdt.core.search.SearchRequestor() {
              @Override
              public void acceptSearchMatch(org.eclipse.jdt.core.search.SearchMatch match) {
                result.add(
                    match.getResource().getName()
                        + ":"
                        + (match.getAccuracy() == org.eclipse.jdt.core.search.SearchMatch.A_ACCURATE
                            ? "exact"
                            : "potential"));
              }
            },
            MONITOR);
    return result;
  }

  /** The problems a reconcile reports, as the editor gets them. */
  private static List<String> reconcile(IFile file) throws Exception {
    List<String> messages = new ArrayList<>();
    org.eclipse.jdt.core.IProblemRequestor requestor =
        new org.eclipse.jdt.core.IProblemRequestor() {
          @Override
          public void acceptProblem(org.eclipse.jdt.core.compiler.IProblem problem) {
            messages.add(problem.getMessage());
          }

          @Override
          public void beginReporting() {}

          @Override
          public void endReporting() {}

          @Override
          public boolean isActive() {
            return true;
          }
        };
    ICompilationUnit copy =
        JavaCore.createCompilationUnitFrom(file)
            .getWorkingCopy(
                new org.eclipse.jdt.core.WorkingCopyOwner() {
                  @Override
                  public org.eclipse.jdt.core.IProblemRequestor getProblemRequestor(
                      ICompilationUnit unit) {
                    return requestor;
                  }
                },
                MONITOR);
    try {
      copy.reconcile(org.eclipse.jdt.core.dom.AST.getJLSLatest(), true, null, MONITOR);
    } finally {
      copy.discardWorkingCopy();
    }
    return messages;
  }

  /** The completions at the end of the marker text. */
  private static List<String> complete(IFile file, String marker) throws Exception {
    ICompilationUnit unit = JavaCore.createCompilationUnitFrom(file);
    int offset = unit.getSource().indexOf(marker) + marker.length();
    List<String> result = new ArrayList<>();
    unit.codeComplete(
        offset,
        new org.eclipse.jdt.core.CompletionRequestor() {
          @Override
          public void accept(org.eclipse.jdt.core.CompletionProposal proposal) {
            result.add(new String(proposal.getCompletion()));
          }
        });
    return result;
  }

  private static java.util.Map<String, String> compliance() {
    java.util.Map<String, String> options = JavaCore.getOptions();
    JavaCore.setComplianceOptions("21", options);
    // As in the Eclipse IDE ("Hide proposals not visible in the invocation context").
    options.put(JavaCore.CODEASSIST_VISIBILITY_CHECK, JavaCore.ENABLED);
    return options;
  }

  private static IClasspathEntry[] classpath(IProject project) {
    IPath root = project.getFullPath();
    IClasspathAttribute test = JavaCore.newClasspathAttribute(IClasspathAttribute.TEST, "true");
    List<IClasspathEntry> entries = new ArrayList<>();
    entries.add(JavaCore.newSourceEntry(root.append("src/main/java")));
    entries.add(
        JavaCore.newSourceEntry(
            root.append("src/test/java"),
            new IPath[0],
            new IPath[0],
            root.append("bin-test"),
            new IClasspathAttribute[] {test}));
    entries.add(
        JavaCore.newLibraryEntry(
            IPath.fromOSString(System.getProperty("java.home") + "/lib/jrt-fs.jar"), null, null));
    for (String jar :
        System.getProperty("glassbox.it.libraries").split(java.io.File.pathSeparator)) {
      entries.add(JavaCore.newLibraryEntry(IPath.fromOSString(jar), null, null));
    }
    return entries.toArray(IClasspathEntry[]::new);
  }

  private static IFile write(IProject project, String path, String text) throws Exception {
    IFile file = project.getFile(path);
    create(file.getParent());
    file.create(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), true, MONITOR);
    return file;
  }

  private static void create(IContainer container) throws Exception {
    if (container instanceof IFolder folder && !folder.exists()) {
      create(folder.getParent());
      folder.create(true, true, MONITOR);
    }
  }

  private static String read(IFile file) throws Exception {
    file.refreshLocal(IResource.DEPTH_ZERO, MONITOR);
    return Files.readString(file.getLocation().toPath());
  }

  private static void build(IProject project) throws Exception {
    project.build(IncrementalProjectBuilder.FULL_BUILD, MONITOR);
  }

  private static IMarker[] markers(IFile file) throws Exception {
    return file.findMarkers(IJavaModelMarker.JAVA_MODEL_PROBLEM_MARKER, true, IResource.DEPTH_ZERO);
  }

  private static List<Integer> problems(IFile file) throws Exception {
    List<Integer> ids = new ArrayList<>();
    for (IMarker marker : markers(file)) {
      if (marker.getAttribute(IMarker.SEVERITY, 0) == IMarker.SEVERITY_ERROR) {
        ids.add(marker.getAttribute(IJavaModelMarker.ID, 0));
      }
    }
    return ids;
  }

  private static List<String> messages(IFile file) throws Exception {
    List<String> messages = new ArrayList<>();
    for (IMarker marker : markers(file)) {
      messages.add(marker.getAttribute(IMarker.MESSAGE, ""));
    }
    return messages;
  }

  private static IJavaCompletionProposal[] fixFor(IFile file, int problem) throws Exception {
    ICompilationUnit unit = JavaCore.createCompilationUnitFrom(file);
    for (IMarker marker : markers(file)) {
      if (marker.getAttribute(IJavaModelMarker.ID, 0) == problem) {
        int start = marker.getAttribute(IMarker.CHAR_START, 0);
        int length = marker.getAttribute(IMarker.CHAR_END, 0) - start;
        GlassBoxQuickFixProcessor processor = new GlassBoxQuickFixProcessor();
        check(processor.hasCorrections(unit, problem), "the processor handles " + problem);
        return processor.getCorrections(
            context(unit, start, length),
            new IProblemLocation[] {location(problem, start, length)});
      }
    }
    throw new AssertionError("no problem " + problem + " in " + file.getName());
  }

  private static void apply(IJavaCompletionProposal[] proposals, String label) throws Exception {
    check(proposals.length >= 1, "a proposal: " + proposals.length);
    ChangeCorrectionProposal proposal = (ChangeCorrectionProposal) proposals[0];
    check(label == null || label.equals(proposal.getName()), "label: " + proposal.getName());
    Change change = proposal.getChange();
    change.initializeValidationData(MONITOR);
    check(change.isValid(MONITOR).isOK(), "the change is valid");
    change.perform(MONITOR);
  }

  /** The quick assists at the first place of {@code marker} in the file, as proposals. */
  private static IJavaCompletionProposal[] assistsAt(IFile file, String marker) throws Exception {
    ICompilationUnit unit = JavaCore.createCompilationUnitFrom(file);
    int offset = read(file).indexOf(marker);
    check(offset >= 0, "marker " + marker + " in " + file.getName());
    return new GlassBoxQuickAssistProcessor()
        .getAssists(context(unit, offset, 0), new IProblemLocation[0]);
  }

  /** The labels of the quick assists at {@code marker}. */
  private static List<String> assists(IFile file, String marker) throws Exception {
    return Arrays.stream(assistsAt(file, marker))
        .map(proposal -> ((ChangeCorrectionProposal) proposal).getName())
        .toList();
  }

  /** The quick assist labelled {@code label} at {@code marker}, alone, to apply. */
  private static IJavaCompletionProposal[] assist(IFile file, String marker, String label)
      throws Exception {
    return Arrays.stream(assistsAt(file, marker))
        .filter(proposal -> ((ChangeCorrectionProposal) proposal).getName().equals(label))
        .toArray(IJavaCompletionProposal[]::new);
  }

  private static IInvocationContext context(ICompilationUnit unit, int offset, int length) {
    CompilationUnit ast = JavaModelProject.parse(unit);
    return (IInvocationContext)
        Proxy.newProxyInstance(
            Scenario.class.getClassLoader(),
            new Class<?>[] {IInvocationContext.class},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "getCompilationUnit" -> unit;
                  case "getSelectionOffset" -> offset;
                  case "getSelectionLength" -> length;
                  case "getASTRoot" -> ast;
                  case "getCoveringNode" -> NodeFinder.perform(ast, offset, length);
                  case "getCoveredNode" -> new NodeFinder(ast, offset, length).getCoveredNode();
                  default -> throw new UnsupportedOperationException(method.getName());
                });
  }

  private static IProblemLocation location(int problem, int offset, int length) {
    return (IProblemLocation)
        Proxy.newProxyInstance(
            Scenario.class.getClassLoader(),
            new Class<?>[] {IProblemLocation.class},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "getProblemId" -> problem;
                  case "getOffset" -> offset;
                  case "getLength" -> length;
                  case "isError" -> true;
                  case "getMarkerType" -> IJavaModelMarker.JAVA_MODEL_PROBLEM_MARKER;
                  case "getProblemArguments" -> new String[0];
                  default -> throw new UnsupportedOperationException(method.getName());
                });
  }

  /**
   * The click on the line "N uses in tests": the query's result holds exactly the uses the line
   * counts, none of the main code's, each at its offset; a member nobody uses gives an empty
   * result; and the page that shows it is registered.
   */
  private static void opensTheCountedUsesInTheSearchView(
      IProject project, IFile calc, OpenedCodeMinings.Entry entry) throws Exception {
    // The Search view's listeners need a workbench, which this headless run does not have.
    UsesSearchQuery query =
        new UsesSearchQuery(entry.element(), com.macstab.glassbox.jdt.fixes.TestUses::of);
    check(query.run(MONITOR).isOK(), "the query runs");
    UsesSearchResult result = (UsesSearchResult) query.getSearchResult();
    int counted = Integer.parseInt(entry.label().replaceAll(".* · (\\d+) uses? in tests", "$1"));
    check(counted == 2, "the line counts two uses: " + entry.label());
    check(
        result.getMatchCount() == counted,
        "the result holds the counted uses: " + result.getMatchCount());
    List<String> files =
        Arrays.stream(result.getElements()).map(e -> ((IFile) e).getName()).sorted().toList();
    check(
        files.equals(List.of("CalcTest.java", "ReflectionTest.java")),
        "the uses are in the test files, not in the main code: " + files);
    for (Object element : result.getElements()) {
      IFile file = (IFile) element;
      String source = read(file);
      for (org.eclipse.search.ui.text.Match match : result.getMatches(file)) {
        check(
            source.startsWith("state", match.getOffset()) && match.getLength() == "state".length(),
            "the match points at the use: " + file.getName() + "@" + match.getOffset());
        check(
            source
                .lines()
                .toList()
                .get(((UsesMatch) match).line() - 1)
                .strip()
                .equals(((UsesMatch) match).text()),
            "the match carries its line: " + ((UsesMatch) match).text());
      }
    }
    check(
        query.getLabel().equals("'Calc.state' - 2 uses in tests"),
        "the label names the member: " + query.getLabel());
    check(result.getImageDescriptor() != null, "the result has an icon");

    // What the editor asks for: a mining above each opened member, for a Java file only.
    var document = new org.eclipse.jface.text.Document(read(calc));
    var provided = minings(calc, document);
    check(provided.size() == 1, "one mining above the opened field: " + provided);
    check(minings(project.getFile("notes.txt"), document).isEmpty(), "none for another file");
    check(minings(null, document).isEmpty(), "none without an editor");

    IFile idle =
        write(
            project,
            "src/main/java/com/acme/Idle.java",
            """
            package com.acme;

            import com.macstab.glassbox.GlassBox;

            public class Idle {
              @GlassBox("") private int unused;
            }
            """);
    ICompilationUnit idleUnit = JavaCore.createCompilationUnitFrom(idle);
    List<OpenedCodeMinings.Entry> idleMinings =
        OpenedCodeMinings.minings(
            idleUnit, new org.eclipse.jface.text.Document(idleUnit.getSource()), MONITOR);
    check(
        idleMinings.size() == 1 && idleMinings.get(0).label().endsWith("· 0 uses in tests"),
        "the line says no uses: " + idleMinings);
    UsesSearchQuery none =
        new UsesSearchQuery(
            idleMinings.get(0).element(), com.macstab.glassbox.jdt.fixes.TestUses::of);
    check(none.run(MONITOR).isOK(), "the query of an unused member runs");
    check(
        !((UsesSearchResult) none.getSearchResult()).hasMatches()
            && none.getLabel().equals("'Idle.unused' - 0 uses in tests"),
        "an unused member gives an empty result: " + none.getLabel());
    idle.delete(true, MONITOR);

    var page =
        Arrays.stream(
                org.eclipse.core.runtime.Platform.getExtensionRegistry()
                    .getConfigurationElementsFor("org.eclipse.search.searchResultViewPages"))
            .filter(e -> "com.macstab.glassbox.eclipse.usesPage".equals(e.getAttribute("id")))
            .findFirst();
    check(page.isPresent(), "the Search view page is registered");
    check(
        UsesSearchResult.class.getName().equals(page.get().getAttribute("searchResultClass")),
        "the page is registered for the result of the query");
    // Its constructor needs the workbench's display, which this headless run does not have.
    check(
        UsesSearchPage.class.getName().equals(page.get().getAttribute("class")),
        "the page is the class of the bundle");
  }

  /** The code minings the provider offers for a file open in an editor, none without one. */
  private static List<? extends org.eclipse.jface.text.codemining.ICodeMining> minings(
      IFile file, org.eclipse.jface.text.IDocument document) throws Exception {
    var editor =
        file == null
            ? null
            : (org.eclipse.ui.texteditor.ITextEditor)
                Proxy.newProxyInstance(
                    Scenario.class.getClassLoader(),
                    new Class<?>[] {org.eclipse.ui.texteditor.ITextEditor.class},
                    (proxy, method, args) ->
                        switch (method.getName()) {
                          case "getEditorInput" -> new org.eclipse.ui.part.FileEditorInput(file);
                          default -> throw new UnsupportedOperationException(method.getName());
                        });
    OpenedCodeMinings provider = new OpenedCodeMinings();
    provider.setContext(
        new org.eclipse.core.runtime.IAdaptable() {
          @Override
          public <T> T getAdapter(Class<T> type) {
            return type == org.eclipse.ui.texteditor.ITextEditor.class ? type.cast(editor) : null;
          }
        });
    return provider.provideCodeMinings(viewer(document), MONITOR).get();
  }

  private static void check(boolean condition, String what) {
    if (!condition) {
      throw new AssertionError(what);
    }
  }
}
