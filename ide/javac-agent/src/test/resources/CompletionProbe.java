/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
import java.io.File;
import java.util.List;

import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

/**
 * Asks javac, as NetBeans' code completion does (Trees.isAccessible), whether Calc.state is
 * accessible at the return statement of each given file. Arguments: classpath, files.
 */
public class CompletionProbe {
  public static void main(String[] args) throws Exception {
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    StandardJavaFileManager files = compiler.getStandardFileManager(null, null, null);
    List<File> sources = java.util.Arrays.stream(args).skip(1).map(File::new).toList();
    JavacTask task =
        (JavacTask)
            compiler.getTask(
                null,
                files,
                d -> {},
                List.of("-proc:none", "-cp", args[0]),
                null,
                files.getJavaFileObjectsFromFiles(sources));
    Iterable<? extends CompilationUnitTree> units = task.parse();
    task.analyze();
    Trees trees = Trees.instance(task);
    TypeElement calc = task.getElements().getTypeElement("com.acme.Calc");
    Element state =
        calc.getEnclosedElements().stream()
            .filter(e -> e.getSimpleName().contentEquals("state"))
            .findFirst()
            .orElseThrow();
    for (CompilationUnitTree unit : units) {
      new TreePathScanner<Void, Void>() {
        @Override
        public Void visitReturn(ReturnTree tree, Void unused) {
          TreePath path = getCurrentPath();
          boolean accessible =
              trees.isAccessible(trees.getScope(path), state, (DeclaredType) calc.asType());
          System.out.println(new File(unit.getSourceFile().toUri()).getName() + "=" + accessible);
          return null;
        }
      }.scan(unit, null);
    }
  }
}
