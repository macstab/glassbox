/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */

/**
 * The logic the Eclipse ({@code glassbox-jdt}) and javac ({@code glassbox-javac-agent}) compiler
 * agents share: locating and caching the policy for a source file, cached reflective lookups on
 * compiler-internal objects, and the compiler-independent shape of an access decision. Each agent
 * keeps only its own adapter onto the compiler's bindings or symbols.
 */
package com.macstab.glassbox.agent;
