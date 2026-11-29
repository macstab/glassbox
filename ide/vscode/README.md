# GlassBox for VS Code

Adds the GlassBox JDT agent to the Java language server of *Language Support for Java by Red Hat*. Test code then
uses members opened by `@GlassBox` and `@GlassBoxFor` without access errors, exactly where the GlassBox build
allows it; main code keeps every access error.

On activation the extension appends `-javaagent:<extension>/agent/glassbox-jdt.jar` to `java.jdt.ls.vmargs`
(user settings) and offers to reload the window. *GlassBox: Remove the agent from the Java language server*
undoes it.

Run tests with Gradle or Maven. Details and limits: [docs/ide.md](https://github.com/macstab/glassbox/blob/main/docs/ide.md).
