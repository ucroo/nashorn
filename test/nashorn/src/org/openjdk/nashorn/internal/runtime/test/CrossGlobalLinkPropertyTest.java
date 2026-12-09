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

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.SimpleScriptContext;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * @summary Property: a compiled script gives the same result in a global
 * whether or not its call sites were first linked in another global. Object
 * literals of one script share a property map across globals, while each global
 * has its own Object.prototype, with its own layout and its own kind of
 * property (if any) under the name the script reads and writes.
 */
@SuppressWarnings("javadoc")
public class CrossGlobalLinkPropertyTest {
    private static final int CASES = 60;

    /** What a global's Object.prototype has under the name P. */
    private static final String[] KINDS = {
        "",
        "Object.prototype.P = 'proto';",
        "Object.defineProperty(Object.prototype, 'P', { value: 'fixed', writable: false, configurable: true });",
        "Object.defineProperty(Object.prototype, 'P', { get: function() { return 'got' }, set: function(v) { log.push('set ' + v) }, configurable: true });",
        "Object.defineProperty(Object.prototype, 'P', { get: function() { return 'only got' }, configurable: true });",
        "Object.defineProperty(Object.prototype, 'P', { set: function(v) { log.push('set only ' + v) }, configurable: true });",
    };

    /** Writes, then reads, P on fresh literals: the same text, and so the same compiled code, in every global. */
    private static String shared(final boolean strict) {
        return "(function() {\n" +
               (strict ? "  'use strict';\n" : "") +
               "  function w(o, v) { o.P = v; return o; }\n" +
               "  function r(o) { return o.P; }\n" +
               "  var out = [];\n" +
               "  for (var i = 0; i < 4; i++) {\n" +
               "    var o = {};\n" +
               "    try { w(o, i); out.push('own=' + Object.getOwnPropertyNames(o) + ' read=' + r(o)); }\n" +
               "    catch (e) { out.push(e.name); }\n" +
               "  }\n" +
               "  return out.join('; ') + ' | log=' + log.join(',');\n" +
               "})()";
    }

    private static String prelude(final int padding, final int kind) {
        final StringBuilder sb = new StringBuilder("var log = [];\n");
        for (int i = 0; i < padding; i++) {
            sb.append("Object.prototype.pad").append(i).append(" = ").append(i).append(";\n");
        }
        return sb.append(KINDS[kind]).toString();
    }

    @DataProvider
    public static Object[][] cases() {
        final long seed = Long.getLong("test.seed", System.nanoTime());
        final Random random = new Random(seed);
        final List<Object[]> cases = new ArrayList<>();
        for (int i = 0; i < CASES; i++) {
            cases.add(new Object[] { seed, random.nextBoolean(),
                    random.nextInt(6), random.nextInt(KINDS.length), random.nextInt(6), random.nextInt(KINDS.length) });
        }
        return cases.toArray(new Object[0][]);
    }

    @Test(dataProvider = "cases")
    public void resultDoesNotDependOnAnotherGlobalsLinks(final long seed, final boolean strict,
            final int firstPadding, final int firstKind, final int secondPadding, final int secondKind) throws Exception {
        final String script = shared(strict);
        final String what = "seed " + seed + ", strict " + strict + ", first " + firstPadding + "/" + firstKind +
                ", second " + secondPadding + "/" + secondKind;

        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        final ScriptContext first = newContext(engine);
        final ScriptContext second = newContext(engine);
        engine.eval(prelude(firstPadding, firstKind), first);
        engine.eval(prelude(secondPadding, secondKind), second);
        final Object fromFirst = engine.eval(script, first);
        final Object fromSecond = engine.eval(script, second);

        assertEquals(fromFirst, alone(prelude(firstPadding, firstKind), script), what);
        assertEquals(fromSecond, alone(prelude(secondPadding, secondKind), script), what);
    }

    /** The result in a fresh engine, whose code has never been linked in another global. */
    private static Object alone(final String prelude, final String script) throws Exception {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        engine.eval(prelude);
        return engine.eval(script);
    }

    private static ScriptContext newContext(final ScriptEngine engine) {
        final ScriptContext context = new SimpleScriptContext();
        context.setBindings(engine.createBindings(), ScriptContext.ENGINE_SCOPE);
        return context;
    }
}
