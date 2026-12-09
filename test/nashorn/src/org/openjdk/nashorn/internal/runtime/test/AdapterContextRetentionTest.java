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
import static org.testng.Assert.assertSame;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import javax.script.ScriptEngine;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.openjdk.nashorn.internal.runtime.Context;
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

    private static WeakReference<?> runEngine(final int n) throws Exception {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        final Object result = engine.eval("Java.type('" + TYPE + "').invoke(function(x) { return x + 1 }, " + n + ")");
        assertEquals(((Number) result).intValue(), n + 1);
        return (WeakReference<?>) engine.eval("Java.type('" + TYPE + "').currentContext()");
    }
}
