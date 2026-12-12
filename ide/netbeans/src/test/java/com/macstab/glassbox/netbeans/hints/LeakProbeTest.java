package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;

class LeakProbeTest {
  @TempDir Path dir;

  @Test
  void deletedTestFileStaysInTheUnboundedCache() throws Exception {
    HintTest.create();
    String calc =
        "package com.acme;\nimport com.macstab.glassbox.GlassBox;\npublic class Calc { @GlassBox private int state; }\n";
    w("src/main/java/com/acme/Calc.java", calc);
    w(
        "src/main/java/com/macstab/glassbox/GlassBox.java",
        "package com.macstab.glassbox;\npublic @interface GlassBox { String value() default \"\"; }\n");
    w(
        "src/test/java/com/acme/CalcTest.java",
        "package com.acme;\nclass CalcTest { int u(Calc c) { return c.state; } }\n");
    FileObject main = fo("src/main/java");
    FileObject tests = fo("src/test/java");
    FileObject calcFo = fo("src/main/java/com/acme/Calc.java");
    ClassPath cp = ClassPathSupport.createClassPath(main);
    var opened = DeclarationChecks.opened(new StandaloneProject(cp, null).parse(calc, "Calc.java"));
    TestUseCounter.withUses(calcFo, calc, opened, List.of(tests), cp, null);
    FileObject t = fo("src/test/java/com/acme/CalcTest.java");
    t.delete();
    TestUseCounter.withUses(calcFo, calc, opened, List.of(tests), cp, null);
    Field f = TestUseCounter.class.getDeclaredField("PARSED");
    f.setAccessible(true);
    assertThat(((Map<?, ?>) f.get(null)).containsKey(t))
        .as("deleted file still cached with its syntax tree")
        .isFalse();
  }

  private void w(String r, String c) throws Exception {
    Path p = dir.resolve(r);
    Files.createDirectories(p.getParent());
    Files.writeString(p, c);
  }

  private FileObject fo(String r) {
    FileUtil.refreshFor(dir.toFile());
    return FileUtil.toFileObject(FileUtil.normalizeFile(dir.resolve(r).toFile()));
  }
}
