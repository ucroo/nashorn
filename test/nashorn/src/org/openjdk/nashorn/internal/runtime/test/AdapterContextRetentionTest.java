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
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.fail;

import java.lang.invoke.MethodHandles;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.script.ScriptEngine;
import jdk.dynalink.beans.StaticClass;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.openjdk.nashorn.api.scripting.ScriptObjectMirror;
import org.openjdk.nashorn.internal.runtime.Context;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * @summary A context whose script functions were called through a Java adapter
 * must not be kept alive by that adapter once its engine is dropped. The adapter
 * class is shared by all contexts, but each context links the adapter's calls in
 * call sites of its own.
 */
@SuppressWarnings("javadoc")
public class AdapterContextRetentionTest {
    private static final String TYPE = AdapterContextRetentionTest.class.getName();

    /** A SAM type only this test adapts, so no other test's engines share its adapter. */
    public interface Callback {
        Object call(Object arg);
    }

    public static Object invoke(final Callback callback, final Object arg) {
        return callback.call(arg);
    }

    public static Class<?> adapterClassOf(final Callback callback) {
        return callback.getClass();
    }

    /** Instantiates and calls the adapter from Java, so no script call site is linked to the adapter class. */
    public static WeakReference<Class<?>> callAndForget(final StaticClass adapter, final Object arg, final Object expected) throws Exception {
        final Callback callback = (Callback) adapter.getRepresentedClass().getConstructor().newInstance();
        assertEquals(((Number) callback.call(arg)).intValue(), ((Number) expected).intValue());
        return new WeakReference<>(adapter.getRepresentedClass());
    }

    public static WeakReference<Context> currentContext() {
        return new WeakReference<>(Context.getContext());
    }

    @Test
    public void contextsAreNotRetainedByAdapterCallSites() throws Exception {
        final List<WeakReference<?>> refs = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            refs.add(runEngine(i));
        }
        for (int i = 0; i < 100 && refs.stream().anyMatch(r -> r.get() != null); i++) {
            System.gc();
            Thread.sleep(10);
        }
        assertEquals(refs.stream().filter(r -> r.get() != null).count(), 0L, "contexts still reachable after their engines were dropped");
    }

    @Test
    public void adapterClassIsSharedAcrossContexts() throws Exception {
        final String script = "var T = Java.type('" + TYPE + "'); " +
                "Java.to([T.adapterClassOf(function(x) { return x }), T.adapterClassOf(function(x) { return x })])";
        final ScriptEngine first = new NashornScriptEngineFactory().getScriptEngine();
        final ScriptEngine second = new NashornScriptEngineFactory().getScriptEngine();
        final Object[] fromFirst = (Object[]) first.eval(script);
        final Object[] fromSecond = (Object[]) second.eval(script);
        assertSame(fromFirst[0], fromFirst[1]);
        assertSame(fromFirst[0], fromSecond[0]);
    }

    /** Adapter methods set their global before their call sites run, so having none is a bug, not a case to link. */
    @Test
    public void adapterCallSiteWithoutAContextIsAnError() {
        assertNull(Context.getGlobal());
        final AtomicBoolean linked = new AtomicBoolean();
        try {
            Context.getAdapterCallSiteInvoker(new Object(), site -> {
                linked.set(true);
                return MethodHandles.constant(Object.class, null);
            });
            fail("expected an IllegalStateException");
        } catch (final IllegalStateException expected) {
            assertFalse(linked.get());
        }
    }

    @DataProvider
    public static Object[][] classOverrideRuns() {
        final long seed = Long.getLong("test.seed", System.nanoTime());
        final Random random = new Random(seed);
        final Object[][] runs = new Object[5][];
        for (int i = 0; i < runs.length; i++) {
            runs[i] = new Object[] { seed, 1 + random.nextInt(40), random.nextInt(1000) };
        }
        return runs;
    }

    /**
     * Property: in a live engine, any number of adapter classes with class-level overrides can be unloaded once the
     * script drops them, after their methods have run.
     */
    @Test(dataProvider = "classOverrideRuns")
    public void classOverrideAdaptersAreNotRetainedByALiveContext(final long seed, final int count, final int base) throws Exception {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        final ScriptObjectMirror refs = (ScriptObjectMirror) engine.eval(
                "(function() {\n" +
                "  var T = Java.type('" + TYPE + "'), refs = [];\n" +
                "  for (var i = 0; i < " + count + "; i++) {\n" +
                "    var k = " + base + " + i;\n" +
                "    refs.push(T.callAndForget(Java.extend(T.Callback, { call: function(x) { return x + k } }), i, " + base + " + 2 * i));\n" +
                "  }\n" +
                "  return refs;\n" +
                "})()");
        final List<WeakReference<?>> classes = new ArrayList<>();
        for (final Object ref : refs.values()) {
            classes.add((WeakReference<?>) ref);
        }
        for (int i = 0; i < 100 && classes.stream().anyMatch(r -> r.get() != null); i++) {
            System.gc();
            Thread.sleep(10);
        }
        assertEquals(classes.stream().filter(r -> r.get() != null).count(), 0L,
                "adapter classes still reachable from a live engine (seed " + seed + ", count " + count + ")");
        assertEquals(((Number) engine.eval("1 + 1")).intValue(), 2);
    }

    private static WeakReference<?> runEngine(final int n) throws Exception {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        final Object result = engine.eval("Java.type('" + TYPE + "').invoke(function(x) { return x + 1 }, " + n + ")");
        assertEquals(((Number) result).intValue(), n + 1);
        return (WeakReference<?>) engine.eval("Java.type('" + TYPE + "').currentContext()");
    }
}
