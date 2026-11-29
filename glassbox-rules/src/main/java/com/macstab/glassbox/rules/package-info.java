/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */

/**
 * Rule engine of GlassBox.
 *
 * <p>Works on a neutral element model, without ASM or javac types, so that the bytecode
 * transformer, the javac plugin and IDE plugins evaluate exactly the same rules.
 */
@NullMarked
package com.macstab.glassbox.rules;

import org.jspecify.annotations.NullMarked;
