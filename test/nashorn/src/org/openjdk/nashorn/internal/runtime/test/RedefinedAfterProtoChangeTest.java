/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */

package org.openjdk.nashorn.internal.runtime.test;

import static org.testng.Assert.assertEquals;

import java.util.Random;
import javax.script.ScriptEngine;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * @summary Linked reads must follow changes to the objects on the prototype
 * chain. Nashorn 15.6 and 15.7 lost track of an object's own properties when
 * the object, or any object sharing its property map, got a new prototype:
 * a read linked before that, of a property the object owns, kept reading the
 * old slot after the property was deleted and defined again. It returned the
 * accessor's internal object instead of calling a getter, or another
 * property's value.
 */
@SuppressWarnings("javadoc")
public class RedefinedAfterProtoChangeTest {

    /** The minimal case: owner L1 gets a new prototype, then x is deleted and redefined as an accessor. */
    @Test
    public void accessorRedefinedAfterOwnerGetsANewPrototype() throws Exception {
        assertEquals(eval(
                "var L2 = {}, L1 = Object.create(L2), L0 = Object.create(L1);\n" +
                "L1.x = 'start';\n" +
                "function r(o) { return o.x; }\n" +
                "r(L0); r(L0);\n" +
                "Object.setPrototypeOf(L1, Object.create(L2));\n" +
                "delete L1.x;\n" +
                "Object.defineProperty(L1, 'x', { get: function() { return 'g2' }, configurable: true });\n" +
                "r(L0);"), "g2");
    }

    /** The same through a sibling: an object sharing the owner's map gets the new prototype, not the owner. */
    @Test
    public void dataMovedAfterASiblingGetsANewPrototype() throws Exception {
        assertEquals(eval(
                "var P = {}, L1 = Object.create(P), S1 = Object.create(P), L0 = Object.create(L1);\n" +
                "L1.x = 'start'; S1.x = 'sibling';\n" +
                "function r(o) { return o.x; }\n" +
                "r(L0); r(L0);\n" +
                "Object.setPrototypeOf(S1, {});\n" +
                "delete L1.x; L1.pad = 'pad'; L1.x = 'moved';\n" +
                "r(L0);"), "moved");
    }

    /**
     * The same where the owner's new map comes from the prototype history: a sibling with the same map moved to the
     * same prototype first, before the read was linked, so the history's map does not know of the read.
     */
    @Test
    public void dataMovedAfterAMoveToAPrototypeInTheHistory() throws Exception {
        assertEquals(eval(
                "var P = {}, Q = {}, A = Object.create(P), B = Object.create(P);\n" +
                "A.x = 'other'; B.x = 'start';\n" +
                "Object.setPrototypeOf(A, Q);\n" +
                "var R = Object.create(B);\n" +
                "function r(o) { return o.x; }\n" +
                "r(R); r(R);\n" +
                "Object.setPrototypeOf(B, Q);\n" +
                "delete B.x; B.pad = 'pad'; B.x = 'moved';\n" +
                "r(R);"), "moved");
    }

    /**
     * Without any new prototype: another object with the same map added u first, so the map for "plus u" was
     * cached before the read of the missing x was linked, and does not know of the read. Objects made by
     * Object.create(null) share one map in the whole JVM, so the names are new to each run: with names some earlier
     * test used, that map's cached transitions may already know of a read of x.
     */
    @Test
    public void missingReadAfterTheTransitionWasCachedEarlier() throws Exception {
        final String tag = Long.toString(System.nanoTime(), 36);
        assertEquals(eval((
                "var B1 = Object.create(null); B1.U_NAME = 0;\n" +
                "var L1 = Object.create(null), L0 = Object.create(L1);\n" +
                "function r(o) { return o.X_NAME; }\n" +
                "r(L0); r(L0);\n" +
                "L1.U_NAME = 0;\n" +
                "Object.defineProperty(L1, 'X_NAME', { get: function() { return 'g1' }, configurable: true });\n" +
                "r(L0);").replace("U_NAME", "u" + tag).replace("X_NAME", "x" + tag)), "g1");
    }

    /** One change to the chain; L, S, Q, step and the levels are in scope where it runs. */
    private static final String[] CHANGES = {
        "L[k].x = 'v' + step;",
        "delete L[k].x;",
        "Object.defineProperty(L[k], 'x', { get: function() { return 'g' + step }, configurable: true });",
        "Object.defineProperty(L[k], 'x', { get: function() { return 'gs' + step }, set: function(v) {}, configurable: true });",
        "Object.defineProperty(L[k], 'x', { value: 'ro' + step, writable: false, configurable: true });",
        // Padding names come from a small pool, so that L[k] and its sibling take the same transitions.
        "L[k]['pad' + (step % 3)] = step;",
        "delete L[k]['pad' + (step % 3)];",
        // New prototypes: a fresh object in between, straight back to the next level (often a proto history hit),
        // or the same for the sibling that shares L[k]'s map.
        "Object.setPrototypeOf(L[k], Object.create(L[k + 1]));",
        "Object.setPrototypeOf(L[k], L[k + 1]);",
        "Object.setPrototypeOf(S[k], Object.create(L[k + 1]));",
        "Object.setPrototypeOf(S[k], L[k + 1]);",
        // Q[k] is one alternative prototype per level, so moves of L[k] and S[k] to it hit the prototype history.
        "Object.setPrototypeOf(L[k], Q[k]);",
        "Object.setPrototypeOf(S[k], Q[k]);",
        "S[k].x = 's' + step;",
        // Siblings taking transitions first, so L[k] later moves to maps cached before its reads were linked.
        "S[k]['pad' + (step % 3)] = step;",
        "S[k].y = 'sy' + step;",
        // y starts missing everywhere, so its reads are linked as missing first.
        "L[k].y = 'y' + step;",
        "Object.defineProperty(L[k], 'y', { get: function() { return 'gy' + step }, configurable: true });",
        "delete L[k].y;",
        "Object.freeze(L[k]);",
    };

    @DataProvider
    public static Object[][] runs() {
        final long seed = Long.getLong("test.seed", System.nanoTime());
        final Object[][] runs = new Object[80][];
        for (int i = 0; i < runs.length; i++) {
            runs[i] = new Object[] { seed, i };
        }
        return runs;
    }

    /**
     * Property: after every change in a random sequence of changes to a prototype chain and to objects sharing its
     * maps, reads through call sites linked along the way give what the language's [[Get]] gives.
     */
    @Test(dataProvider = "runs")
    public void linkedReadsFollowChangesToTheChain(final long seed, final int run) throws Exception {
        final Random random = new Random(seed * 31 + run);
        final int depth = 2 + random.nextInt(3);
        final int steps = 5 + random.nextInt(16);
        final StringBuilder plan = new StringBuilder();
        for (int step = 0; step < steps; step++) {
            final int change = random.nextInt(CHANGES.length);
            // Levels 1..depth-1 have a next level and a sibling; level 0 is the receiver of every read.
            final int k = 1 + random.nextInt(depth - 1);
            plan.append(step == 0 ? "" : ",").append("[").append(change).append(",").append(k).append("]");
        }
        final int owner = random.nextInt(depth + 1); // depth: x starts nowhere
        // Half the chains end in an object without a prototype.
        final String last = random.nextBoolean() ? "Object.create(null)" : "{}";

        final String script =
                "var depth = " + depth + ", changes = [" + String.join(",", quoted(CHANGES)) + "];\n" +
                "var L = [], S = [], Q = [];\n" +
                "L[depth] = " + last + ";\n" +
                "for (var k = depth - 1; k >= 0; k--) { L[k] = Object.create(L[k + 1]); S[k] = Object.create(L[k + 1]); Q[k] = Object.create(L[k + 1]); }\n" +
                "if (" + owner + " > 0 && " + owner + " < depth) { L[" + owner + "].x = 'start'; S[" + owner + "].x = 'start'; }\n" +
                // Twins of each level take one transition each before any read is linked, so the maps L[k] first moves
                // to are cached ones, made before the reads registered their switchpoints.
                "for (var k = 1; k < depth; k++) {\n" +
                "  ['pad0', 'pad1', 'pad2', 'x', 'y'].forEach(function(name) {\n" +
                "    var twin = Object.create(L[k + 1]);\n" +
                "    if (k === " + owner + ") { twin.x = 'start'; }\n" +
                "    twin[name] = 'twin';\n" +
                "  });\n" +
                "}\n" +
                // The model: [[Get]] by descriptors, which links nothing on the names read.
                "function model(o, name) {\n" +
                "  for (var p = o; p !== null; p = Object.getPrototypeOf(p)) {\n" +
                "    var d = Object.getOwnPropertyDescriptor(p, name);\n" +
                "    if (d) { return d.get ? d.get.call(o) : ('value' in d ? d.value : undefined); }\n" +
                "  }\n" +
                "  return undefined;\n" +
                "}\n" +
                "function rx(o) { return o.x; }\n" +
                "function rpad(o) { return o.pad0; }\n" +
                "function ry(o) { return o.y; }\n" +
                "function rmissing(o) { return o.nope; }\n" +
                "var readers = { x: rx, pad0: rpad, y: ry, nope: rmissing };\n" +
                "var log = [], bad = [];\n" +
                "function check(when) {\n" +
                "  for (var name in readers) {\n" +
                "    for (var i = 0; i < depth; i++) {\n" +
                "      var linked = String(readers[name](L[i])), expected = String(model(L[i], name));\n" +
                "      if (linked !== expected) { bad.push(when + ': L[' + i + '].' + name + ' read ' + linked + ', expected ' + expected); }\n" +
                "    }\n" +
                "  }\n" +
                "}\n" +
                "for (var w = 0; w < 3; w++) { check('before'); }\n" +
                "var plan = [" + plan + "];\n" +
                "for (var step = 0; step < plan.length && bad.length === 0; step++) {\n" +
                "  var k = plan[step][1], change = changes[plan[step][0]];\n" +
                "  log.push(change.replace(/k \\+ 1/g, String(k + 1)).replace(/\\[k\\]/g, '[' + k + ']').replace(/step - 1/g, String(step - 1)).replace(/step/g, String(step)));\n" +
                "  try { eval(change); } catch (e) { log.push('  // ' + e.name); }\n" +
                "  check('after step ' + step);\n" +
                "}\n" +
                "bad.length === 0 ? '' : bad.join('\\n') + '\\n--- depth ' + depth + ', ends in " + last + ", x starts on L[' + " + owner + " + ']\\n' + log.join('\\n');";
        assertEquals(eval(script), "", "seed " + seed + ", run " + run);
    }

    private static String[] quoted(final String[] strings) {
        final String[] quoted = new String[strings.length];
        for (int i = 0; i < strings.length; i++) {
            quoted[i] = "\"" + strings[i].replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }
        return quoted;
    }

    private static Object eval(final String script) throws Exception {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        return engine.eval(script);
    }
}
