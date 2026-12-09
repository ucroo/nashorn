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

import javax.script.ScriptEngine;
import javax.script.ScriptException;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.testng.annotations.Test;

/**
 * A property read on a primitive that finds the property further up the chain than the primitive's own prototype
 * (on {@code Object.prototype} for a string, say) must see the property deleted or redefined there. The guard of
 * such a link only checks the primitive's own prototype, so it is the switchpoints of the prototype link that have
 * to invalidate it.
 *
 * @test
 * @run testng org.openjdk.nashorn.internal.runtime.test.PrimitiveInheritedPropertyTest
 */
@SuppressWarnings("javadoc")
public class PrimitiveInheritedPropertyTest {

    private static ScriptEngine engine() {
        return new NashornScriptEngineFactory().getScriptEngine();
    }

    @Test
    public void stringSeesDeletedProperty() throws ScriptException {
        final ScriptEngine e = engine();
        e.eval("function f(s) { return s.foo; }");
        e.eval("Object.prototype.foo = 1;");
        assertEquals(e.eval("f('a') + ',' + f('b')"), "1,1");
        e.eval("delete Object.prototype.foo;");
        assertEquals(e.eval("String(f('a'))"), "undefined");
    }

    @Test
    public void numberSeesDeletedProperty() throws ScriptException {
        final ScriptEngine e = engine();
        e.eval("function f(n) { return n.foo; }");
        e.eval("Object.prototype.foo = 'x';");
        assertEquals(e.eval("f(1) + f(2)"), "xx");
        e.eval("delete Object.prototype.foo;");
        assertEquals(e.eval("String(f(1))"), "undefined");
    }

    @Test
    public void stringSeesRedefinedProperty() throws ScriptException {
        final ScriptEngine e = engine();
        e.eval("function f(s) { return s.foo; }");
        e.eval("Object.prototype.foo = 1;");
        assertEquals(e.eval("f('a') + ',' + f('b')"), "1,1");
        e.eval("Object.defineProperty(Object.prototype, 'foo', { get: function() { return 2; }, configurable: true });");
        assertEquals(e.eval("String(f('a'))"), "2");
    }

    @Test
    public void stringSeesDeleteAfterOtherPropertiesAdded() throws ScriptException {
        final ScriptEngine e = engine();
        e.eval("function f(s) { return s.foo; }");
        e.eval("Object.prototype.foo = 1;");
        assertEquals(e.eval("f('a') + ',' + f('b')"), "1,1");
        e.eval("Object.prototype.bar = 2; delete Object.prototype.foo; Object.prototype.baz = 3;");
        assertEquals(e.eval("String(f('a'))"), "undefined");
    }
}
