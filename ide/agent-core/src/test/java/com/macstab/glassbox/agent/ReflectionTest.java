/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** The cached reflective method and field lookups {@link Reflection} probes repeatedly. */
class ReflectionTest {

  @SuppressWarnings("unused")
  private static final class Probe {
    private final String name = "value";

    private String name() {
      return name;
    }
  }

  @Test
  void repeatedLookupsOfTheSameClassAndNameReuseTheCachedMember() throws Exception {
    Probe probe = new Probe();

    Object first = Reflection.call(probe, "name");
    int sizeAfterFirst = cacheSize("METHODS");
    Object second = Reflection.call(probe, "name");
    int sizeAfterSecond = cacheSize("METHODS");

    assertThat(first).isEqualTo("value");
    assertThat(second).isEqualTo("value");
    assertThat(sizeAfterSecond).isEqualTo(sizeAfterFirst);
  }

  @Test
  void aMissingMemberIsCachedTooAndKeepsReturningNull() throws Exception {
    Probe probe = new Probe();

    assertThat(Reflection.call(probe, "doesNotExist")).isNull();
    int size = cacheSize("METHODS");
    assertThat(Reflection.call(probe, "doesNotExist")).isNull();

    assertThat(cacheSize("METHODS")).isEqualTo(size);
  }

  @Test
  void aMemberThatCannotBeMadeAccessibleIsCachedAsMissingToo() throws Exception {
    // String.value is private in java.base, which does not open java.lang to the agent.
    assertThat(Reflection.field("text", "value")).isNull();

    assertThat(cacheSize("FIELDS", String.class)).isEqualTo(1);
  }

  @Test
  void aMethodThatCannotBeMadeAccessibleIsCachedAsMissingToo() throws Exception {
    // String.coder() is package-private in java.base, which does not open java.lang to the agent.
    assertThat(Reflection.call("text", "coder")).isNull();

    assertThat(cacheSize("METHODS", String.class)).isEqualTo(1);
  }

  @Test
  void aFieldIsReadByName() {
    Probe probe = new Probe();

    assertThat(Reflection.field(probe, "name")).isEqualTo("value");
    assertThat(Reflection.field(probe, "doesNotExist")).isNull();
  }

  @Test
  void aNullTargetYieldsNullWithoutFailing() {
    assertThat(Reflection.call(null, "name")).isNull();
    assertThat(Reflection.field(null, "name")).isNull();
  }

  @Test
  void twoClassesWithTheSameNameFromTwoClassLoadersResolveTheirOwnMembers() throws Exception {
    byte[] bytes = classBytes();
    String className = Probe.class.getName();

    Class<?> firstType = defineIsolated(className, bytes).loadClass(className);
    Class<?> secondType = defineIsolated(className, bytes).loadClass(className);
    assertThat(firstType).isNotSameAs(secondType);
    assertThat(firstType.getName()).isEqualTo(secondType.getName());

    Object firstInstance = newProbe(firstType);
    Object secondInstance = newProbe(secondType);

    assertThat(Reflection.call(firstInstance, "name")).isEqualTo("value");
    assertThat(Reflection.call(secondInstance, "name")).isEqualTo("value");
  }

  private static Object newProbe(Class<?> type) throws Exception {
    var constructor = type.getDeclaredConstructor();
    constructor.setAccessible(true);
    return constructor.newInstance();
  }

  private static byte[] classBytes() throws IOException {
    String resource = Probe.class.getName().replace('.', '/') + ".class";
    try (InputStream in = Probe.class.getClassLoader().getResourceAsStream(resource)) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      in.transferTo(out);
      return out.toByteArray();
    }
  }

  /** A class loader that defines a single class from given bytes, isolated from the app loader. */
  private static ClassLoader defineIsolated(String className, byte[] bytes) {
    return new ClassLoader(ClassLoader.getPlatformClassLoader()) {
      @Override
      protected Class<?> findClass(String name) throws ClassNotFoundException {
        if (!name.equals(className)) {
          throw new ClassNotFoundException(name);
        }
        return defineClass(name, bytes, 0, bytes.length);
      }
    };
  }

  private static int cacheSize(String fieldName) throws Exception {
    return cacheSize(fieldName, Probe.class);
  }

  private static int cacheSize(String fieldName, Class<?> type) throws Exception {
    Field field = Reflection.class.getDeclaredField(fieldName);
    field.setAccessible(true);
    ClassValue<?> classValue = (ClassValue<?>) field.get(null);
    return ((Map<?, ?>) classValue.get(type)).size();
  }
}
