/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

import com.macstab.glassbox.core.Widening;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.OpenedElement;
import com.macstab.glassbox.rules.Visibility;

/** The access changes decided by pass 1, applied by pass 2. */
public final class Plan {

  /**
   * Identifies a member.
   *
   * @param owner internal name of the declaring class
   * @param name member name
   * @param descriptor member descriptor
   */
  public record MemberKey(String owner, String name, String descriptor)
      implements Comparable<MemberKey> {
    @Override
    public int compareTo(MemberKey other) {
      int result = owner.compareTo(other.owner);
      if (result == 0) {
        result = name.compareTo(other.name);
      }
      return result == 0 ? descriptor.compareTo(other.descriptor) : result;
    }
  }

  /**
   * One planned change with the declaration that caused it.
   *
   * @param element the element before the change
   * @param target the new visibility
   * @param spec the declaration that requested the change
   * @param origin a description of where the request comes from
   * @param grants the test classes that declared {@code @GlassBoxFor}; empty for {@code @GlassBox}
   */
  public record Change(
      ElementInfo element,
      Visibility target,
      GlassBoxSpec spec,
      String origin,
      List<OpenedElement.Grant> grants) {

    /**
     * Creates a change requested by {@code @GlassBox}.
     *
     * @param element the element before the change
     * @param target the new visibility
     * @param spec the declaration
     * @param origin where the request comes from
     */
    public Change(ElementInfo element, Visibility target, GlassBoxSpec spec, String origin) {
      this(element, target, spec, origin, List.of());
    }

    /**
     * Creates a change, copying the grants.
     *
     * @param element the element before the change
     * @param target the new visibility
     * @param spec the declaration
     * @param origin where the request comes from
     * @param grants the test classes that declared {@code @GlassBoxFor}; empty for
     *     {@code @GlassBox}
     */
    public Change {
      grants = List.copyOf(grants);
      // Members of interfaces and annotation types can only be public or private in a class file.
      if (!element.kind().isType()
          && element.ownerKind() != null
          && element.ownerKind().isInterfaceLike()
          && target != Visibility.PRIVATE) {
        target = Visibility.PUBLIC;
      }
    }

    /**
     * Describes the change for the javac plugin.
     *
     * @return the opened element
     */
    public OpenedElement opened() {
      return grants.isEmpty()
          ? OpenedElement.glassBox(element, target, spec)
          : OpenedElement.glassBoxFor(element, target, grants, spec.accept());
    }
  }

  private final Map<String, Change> types = new TreeMap<>();
  private final Map<MemberKey, Change> fields = new TreeMap<>();
  private final Map<MemberKey, Change> methods = new TreeMap<>();

  private final Set<String> unsealed = new TreeSet<>();

  /** Creates an empty plan. */
  public Plan() {}

  /**
   * Records that the copy of a sealed class drops its {@code PermittedSubclasses}, so tests can
   * extend it.
   *
   * @param internalName the internal class name
   */
  public void unseal(String internalName) {
    unsealed.add(internalName);
  }

  /**
   * Tells whether a class loses its {@code PermittedSubclasses}.
   *
   * @param internalName the internal class name
   * @return {@code true} if it is unsealed in the copy
   */
  public boolean isUnsealed(String internalName) {
    return unsealed.contains(internalName);
  }

  /**
   * Records a type change.
   *
   * @param internalName the internal class name
   * @param change the change
   */
  public void type(String internalName, Change change) {
    types.put(internalName, change);
  }

  /**
   * Records a field change.
   *
   * @param key the field
   * @param change the change
   */
  public void field(MemberKey key, Change change) {
    fields.put(key, change);
  }

  /**
   * Records a method or constructor change.
   *
   * @param key the method
   * @param change the change
   */
  public void method(MemberKey key, Change change) {
    methods.put(key, change);
  }

  /**
   * Returns the planned type change.
   *
   * @param internalName the internal class name
   * @return the change, or empty
   */
  public Optional<Change> type(String internalName) {
    return Optional.ofNullable(types.get(internalName));
  }

  /**
   * Returns the planned field change.
   *
   * @param key the field
   * @return the change, or empty
   */
  public Optional<Change> field(MemberKey key) {
    return Optional.ofNullable(fields.get(key));
  }

  /**
   * Returns the planned method change.
   *
   * @param key the method
   * @return the change, or empty
   */
  public Optional<Change> method(MemberKey key) {
    return Optional.ofNullable(methods.get(key));
  }

  /**
   * Returns the packages that contain an opened type or member, as internal names.
   *
   * @return the packages, sorted
   */
  public SortedSet<String> packages() {
    SortedSet<String> result = new TreeSet<>();
    types.keySet().forEach(name -> result.add(packageOf(name)));
    fields.keySet().forEach(key -> result.add(packageOf(key.owner())));
    methods.keySet().forEach(key -> result.add(packageOf(key.owner())));
    unsealed.forEach(name -> result.add(packageOf(name)));
    result.remove("");
    return result;
  }

  private static String packageOf(String internalName) {
    int slash = internalName.lastIndexOf('/');
    return slash < 0 ? "" : internalName.substring(0, slash);
  }

  /**
   * Returns all method changes in a stable order.
   *
   * @return the method changes
   */
  public Map<MemberKey, Change> methods() {
    return methods;
  }

  /**
   * Tells whether any change touches the class file of a class.
   *
   * @param info the class
   * @return {@code true} if the class must be rewritten
   */
  public boolean touches(ClassInfo info) {
    if (types.containsKey(info.name()) || unsealed.contains(info.name())) {
      return true;
    }
    for (ClassInfo.InnerClassEntry entry : info.innerClasses()) {
      if (types.containsKey(entry.name())) {
        return true;
      }
    }
    for (ClassInfo.FieldInfo field : info.fields()) {
      if (fields.containsKey(new MemberKey(info.name(), field.name(), field.descriptor()))) {
        return true;
      }
    }
    for (ClassInfo.MethodInfo method : info.methods()) {
      if (methods.containsKey(new MemberKey(info.name(), method.name(), method.descriptor()))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Tells whether nothing is planned.
   *
   * @return {@code true} without changes
   */
  public boolean isEmpty() {
    return types.isEmpty() && fields.isEmpty() && methods.isEmpty() && unsealed.isEmpty();
  }

  /**
   * Returns all changes as opened elements for the javac plugin.
   *
   * @return the opened elements
   */
  public List<OpenedElement> opened() {
    List<OpenedElement> result = new ArrayList<>();
    for (Map<?, Change> map : List.<Map<?, Change>>of(types, fields, methods)) {
      for (Change change : map.values()) {
        result.add(change.opened());
      }
    }
    return result;
  }

  /**
   * Returns all changes as report entries, ordered by element.
   *
   * @return the widenings
   */
  public List<Widening> widenings() {
    List<Widening> result = new ArrayList<>();
    for (Map<?, Change> map : List.<Map<?, Change>>of(types, fields, methods)) {
      for (Change change : map.values()) {
        result.add(
            new Widening(
                change.element().displayName(),
                change.element().kind(),
                change.element().visibility(),
                change.target(),
                change.origin(),
                change.spec().reason()));
      }
    }
    result.sort(Widening.ORDER);
    return result;
  }
}
