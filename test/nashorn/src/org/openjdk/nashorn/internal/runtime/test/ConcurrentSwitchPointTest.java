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
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.script.ScriptEngine;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.testng.annotations.AfterClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * @summary Engines that run the same code share property maps: a function's
 * {@code prototype} object, {@code Object.create(Object.prototype)},
 * {@code Object.create(null)}, arrays and functions all start from maps shared
 * across the JVM, and take the same transitions as properties are added. The
 * switchpoints a linked read relies on are kept on those maps. Adding one was
 * an unlocked copy-on-write, so two threads adding at once could lose one,
 * and a read linked in one engine then missed its invalidation and kept
 * reading a stale slot. Stock 15.7 lost them while linking; keeping
 * switchpoints with an object that moves to another map added a second way.
 */
@SuppressWarnings("javadoc")
public class ConcurrentSwitchPointTest {
    private static final int THREADS = 8;
    private static final int CASES = 40;
    private static final int ROUNDS = 30;

    /** Prototype objects whose maps are shared by every engine in the JVM. */
    private static final String[] SHARED_PROTOTYPES = {
        "(function() { function F() {} return F.prototype; })()",
        "Object.create(Object.prototype)",
        "Object.create(null)",
        "[]",
        "(function() {})",
    };

    private static final ExecutorService POOL = Executors.newFixedThreadPool(THREADS);
    private static final List<ScriptEngine> ENGINES = new ArrayList<>();
    private static final AtomicInteger SCRIPTS = new AtomicInteger();

    /** Lets every engine reach the same point of its script before going on. */
    public static final class Gate {
        private final CyclicBarrier barrier = new CyclicBarrier(THREADS);

        public void sync() throws Exception {
            barrier.await(30, TimeUnit.SECONDS);
        }
    }

    /** One scenario, run by every engine at once. */
    public static final class Scenario {
        final String body;
        final String expected;
        final String description;

        Scenario(final String body, final String expected, final String description) {
            this.body = body;
            this.expected = expected;
            this.description = description;
        }

        @Override
        public String toString() {
            return description;
        }
    }

    @DataProvider
    public static Object[][] scenarios() {
        final long seed = Long.getLong("test.seed", System.nanoTime());
        final Random random = new Random(seed);
        final Object[][] scenarios = new Object[CASES][];
        for (int i = 0; i < CASES; i++) {
            scenarios[i] = new Object[] { scenario(random, "seed " + seed + ", case " + i) };
        }
        return scenarios;
    }

    /**
     * Builds a prototype P of a shared kind holding x but not nope, and an object below it. Reads of x and nope are
     * linked before or after the point all engines reach together, with P moving to new maps around them. Then x is
     * redefined as a getter or deleted, nope is added, or both, and every linked read must see the change.
     */
    private static Scenario scenario(final Random random, final String label) {
        final StringBuilder body = new StringBuilder();
        body.append("var P = ").append(SHARED_PROTOTYPES[random.nextInt(SHARED_PROTOTYPES.length)]).append(";\n");
        int pads = 0;
        for (int i = random.nextInt(3); i > 0; i--) {
            body.append("P.pad").append(pads).append(" = ").append(pads++).append(";\n");
        }
        body.append("P.x = 'a';\n");
        body.append(random.nextBoolean() ? "var o = Object.create(P);\n" : "var o = Object.create(Object.create(P));\n");

        final String[] names = { "x", "nope" };
        // Each read is linked before everyone syncs (-1), or after that many of P's later moves.
        final int moves = random.nextInt(4);
        final int[] linkAt = new int[names.length];
        for (int r = 0; r < names.length; r++) {
            linkAt[r] = random.nextInt(moves + 2) - 1;
        }
        for (int r = 0; r < names.length; r++) {
            body.append("function r").append(r).append("(o) { return o.").append(names[r]).append("; }\n");
            if (linkAt[r] == -1) {
                body.append("r").append(r).append("(o); r").append(r).append("(o);\n");
            }
        }
        body.append("gate.sync();\n");
        for (int step = 0; step <= moves; step++) {
            for (int r = 0; r < names.length; r++) {
                if (linkAt[r] == step) {
                    body.append("r").append(r).append("(o); r").append(r).append("(o);\n");
                }
            }
            if (step < moves) {
                body.append("P.pad").append(pads).append(" = ").append(pads++).append(";\n");
            }
        }

        final int change = 1 + random.nextInt(3);  // bit 0: x changes, bit 1: nope is added
        String x = "a", nope = "";
        if ((change & 1) != 0) {
            if (random.nextBoolean()) {
                body.append("Object.defineProperty(P, 'x', { get: function() { return 'g'; }, configurable: true });\n");
                x = "g";
            } else {
                body.append("delete P.x;\n");
                x = "";
            }
        }
        if ((change & 2) != 0) {
            body.append("P.nope = 'added';\n");
            nope = "added";
        }
        body.append("return [r0(o), r1(o)].join('|');\n");
        return new Scenario(body.toString(), x + "|" + nope, label + ":\n" + body);
    }

    @Test(dataProvider = "scenarios")
    public void linkedReadsSeeChangesMadeWhileOtherEnginesShareTheMaps(final Scenario scenario) throws Exception {
        final Gate gate = new Gate();
        final AtomicInteger stale = new AtomicInteger();
        final List<Future<?>> futures = new ArrayList<>();
        for (final ScriptEngine engine : engines()) {
            futures.add(POOL.submit(() -> {
                engine.put("gate", gate);
                for (int round = 0; round < ROUNDS; round++) {
                    // A comment unique to each script gives it new call sites, so none of them goes megamorphic.
                    final String script = "// " + SCRIPTS.incrementAndGet() + "\n(function() {\n" + scenario.body + "})()";
                    if (!scenario.expected.equals(engine.eval(script))) {
                        stale.incrementAndGet();
                    }
                }
                return null;
            }));
        }
        for (final Future<?> future : futures) {
            future.get();
        }
        assertEquals(stale.get(), 0, "stale reads out of " + THREADS * ROUNDS + " in " + scenario);
    }

    private static synchronized List<ScriptEngine> engines() {
        if (ENGINES.isEmpty()) {
            final NashornScriptEngineFactory factory = new NashornScriptEngineFactory();
            for (int i = 0; i < THREADS; i++) {
                ENGINES.add(factory.getScriptEngine());
            }
        }
        return ENGINES;
    }

    @AfterClass
    public static void shutDown() {
        POOL.shutdownNow();
    }
}
