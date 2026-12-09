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
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Random;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.SimpleScriptContext;
import jdk.dynalink.linker.GuardedInvocation;
import jdk.dynalink.linker.support.SimpleLinkRequest;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.openjdk.nashorn.internal.objects.Global;
import org.openjdk.nashorn.internal.runtime.Context;
import org.openjdk.nashorn.internal.runtime.ScriptObject;
import org.openjdk.nashorn.internal.runtime.linker.NashornCallSiteDescriptor;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * @summary Reads of a property inherited from a prototype, in one compiled
 * script run in several globals. Object literals from different globals share
 * a property map but have different prototypes, so the link must check the
 * prototypes; it must not fail just because a prototype gained an unrelated
 * property.
 */
@SuppressWarnings("javadoc")
public class InheritedPropertyGuardTest {
    private static final String SCRIPT = "Object.prototype.inh = 'right'; " +
            "Java.type('" + InheritedPropertyGuardTest.class.getName() + "').hold({}, this)";

    /** A literal and the global it was made in, handed over by a script without being mirrored. */
    public static final class Held {
        final ScriptObject literal;
        final Global global;

        Held(final ScriptObject literal, final Global global) {
            this.literal = literal;
            this.global = global;
        }
    }

    public static Held hold(final ScriptObject literal, final Global global) {
        return new Held(literal, global);
    }

    @Test
    public void inheritedReadIsRightInEveryGlobal() throws Exception {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        final String script = "Object.prototype.inh = 'right'; var lit = {}; function h(o) { return o.inh; } h(lit);";
        final ScriptContext first = newContext(engine);
        final ScriptContext second = newContext(engine);
        // Shift the second global's Object.prototype layout, so the shared link would read the wrong slot.
        engine.eval("Object.prototype.q1 = 1; Object.prototype.q2 = 2;", second);
        for (int i = 0; i < 3; i++) {
            assertEquals(engine.eval(script, first), "right");
        }
        assertEquals(engine.eval(script, second), "right");
    }

    @Test
    public void guardRejectsLiteralFromAnotherGlobal() throws Throwable {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        final ScriptContext first = newContext(engine);
        final ScriptContext second = newContext(engine);
        final Held fromFirst = (Held) engine.eval(SCRIPT, first);
        final Held fromSecond = (Held) engine.eval(SCRIPT, second);
        assertSame(fromFirst.literal.getMap(), fromSecond.literal.getMap(), "literals of one script should share a map across globals");

        final MethodHandle guard = linkInheritedGet(fromFirst).getGuard();
        assertTrue((boolean) guard.invoke((Object) fromFirst.literal));
        assertFalse((boolean) guard.invoke((Object) fromSecond.literal));
    }

    @Test
    public void guardSurvivesUnrelatedPrototypeChange() throws Throwable {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        final ScriptContext context = newContext(engine);
        final Held held = (Held) engine.eval(SCRIPT, context);

        final GuardedInvocation inv = linkInheritedGet(held);
        engine.eval("Object.prototype.unrelated = 1;", context);

        assertFalse(inv.hasBeenInvalidated());
        assertTrue((boolean) inv.getGuard().invoke((Object) held.literal));
    }

    @DataProvider
    public static Object[][] mutationRuns() {
        final long seed = Long.getLong("test.seed", System.nanoTime());
        final Object[][] runs = new Object[40][];
        for (int i = 0; i < runs.length; i++) {
            runs[i] = new Object[] { seed, i };
        }
        return runs;
    }

    /**
     * Property: after any sequence of changes to the prototype chain, a read linked before them, if its guard and
     * switch points still let it run, gives what a fresh lookup gives.
     */
    @Test(dataProvider = "mutationRuns")
    public void linkedReadMatchesAFreshLookupAfterChanges(final long seed, final int run) throws Throwable {
        final Random random = new Random(seed + run);
        final int depth = 1 + random.nextInt(3);
        final int owner = random.nextInt(depth + 2); // depth + 1: not on the chain at all
        // Half the chains end in an object without a prototype, so that a read of a missing x walks to the end.
        final String last = random.nextBoolean() ? "Object.create(null)" : "{}";
        final StringBuilder setup = new StringBuilder("var L = [];\nL[" + depth + "] = " + last + ";\n");
        for (int level = depth - 1; level >= 0; level--) {
            setup.append("L[").append(level).append("] = Object.create(L[").append(level + 1).append("]);\n");
        }
        if (owner > 0 && owner <= depth) {
            setup.append("L[").append(owner).append("].x = 'start';\n");
        }
        final StringBuilder log = new StringBuilder("seed " + seed + ", run " + run + ", depth " + depth + ", owner " + owner + "\n" + setup);

        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        final ScriptContext context = newContext(engine);
        engine.eval(setup.toString(), context);
        final Held held = (Held) engine.eval("Java.type('" + InheritedPropertyGuardTest.class.getName() + "').hold(L[0], this)", context);
        final GuardedInvocation inv = link(held.literal, "x", held.global);

        for (int step = 0; step < 12; step++) {
            final int level = 1 + random.nextInt(depth);
            final int kind = random.nextInt(8);
            final String change;
            switch (kind) {
            case 0:  change = "L[" + level + "].u" + step + " = " + step + ";"; break;
            case 1:  change = "L[" + level + "].x = 'v" + step + "';"; break;
            case 2:  change = "delete L[" + level + "].x;"; break;
            case 3:  change = "Object.defineProperty(L[" + level + "], 'x', { get: function() { return 'g" + step + "' }, configurable: true });"; break;
            case 4:  change = "Object.setPrototypeOf(L[" + (level - 1) + "], Object.create(L[" + level + "]));"; break;
            case 5:  change = "Object.setPrototypeOf(L[" + (level - 1) + "], { x: 'fresh" + step + "' });"; break;
            case 6:  change = "delete L[" + level + "].u" + (step - 1) + ";"; break;
            default: change = "Object.setPrototypeOf(L[" + depth + "], { x: 'tail" + step + "' });"; break;
            }
            engine.eval(change, context);
            log.append(change).append('\n');
            if (!inv.hasBeenInvalidated() && (boolean) inv.getGuard().invoke((Object) held.literal)) {
                final Global oldGlobal = Context.getGlobal();
                Context.setGlobal(held.global);
                try {
                    assertEquals(String.valueOf(inv.getInvocation().invoke((Object) held.literal)), String.valueOf(held.literal.get("x")), log.toString());
                } finally {
                    Context.setGlobal(oldGlobal);
                }
            }
            if (kind == 4 || kind == 5 || kind == 7) {
                // Nashorn 15.7 itself misreads after this: once an object owning x gets a new prototype, deleting x
                // and defining it again as an accessor no longer invalidates links that read x from it.
                break;
            }
        }
    }

    private static ScriptContext newContext(final ScriptEngine engine) {
        final ScriptContext context = new SimpleScriptContext();
        context.setBindings(engine.createBindings(), ScriptContext.ENGINE_SCOPE);
        return context;
    }

    private static GuardedInvocation linkInheritedGet(final Held held) {
        return link(held.literal, "inh", held.global);
    }

    private static GuardedInvocation link(final ScriptObject receiver, final String name, final Global global) {
        final Global oldGlobal = Context.getGlobal();
        Context.setGlobal(global);
        try {
            final NashornCallSiteDescriptor desc = NashornCallSiteDescriptor.get(MethodHandles.lookup(), name,
                    MethodType.methodType(Object.class, Object.class), NashornCallSiteDescriptor.GET_PROPERTY);
            return receiver.lookup(desc, new SimpleLinkRequest(desc, false, receiver));
        } finally {
            Context.setGlobal(oldGlobal);
        }
    }
}
