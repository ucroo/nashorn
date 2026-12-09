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

    private static ScriptContext newContext(final ScriptEngine engine) {
        final ScriptContext context = new SimpleScriptContext();
        context.setBindings(engine.createBindings(), ScriptContext.ENGINE_SCOPE);
        return context;
    }

    private static GuardedInvocation linkInheritedGet(final Held held) {
        final ScriptObject receiver = held.literal;
        final Global oldGlobal = Context.getGlobal();
        Context.setGlobal(held.global);
        try {
            final NashornCallSiteDescriptor desc = NashornCallSiteDescriptor.get(MethodHandles.lookup(), "inh",
                    MethodType.methodType(Object.class, Object.class), NashornCallSiteDescriptor.GET_PROPERTY);
            return receiver.lookup(desc, new SimpleLinkRequest(desc, false, receiver));
        } finally {
            Context.setGlobal(oldGlobal);
        }
    }
}
