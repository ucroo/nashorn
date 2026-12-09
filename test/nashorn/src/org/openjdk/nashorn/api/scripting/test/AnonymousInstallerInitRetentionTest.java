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

package org.openjdk.nashorn.api.scripting.test;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.fail;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import javax.script.ScriptEngine;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.testng.annotations.Test;

/**
 * @summary The first engine to compile through the anonymous class installer
 * must not stay reachable for the life of the JVM. On JDK 17+ the installer's
 * one-time setup fails, and the stored failure must not hold on to the script
 * that happened to trigger it.
 *
 * The setup runs once per JVM, so the check runs in a new JVM.
 */
@SuppressWarnings("javadoc")
public class AnonymousInstallerInitRetentionTest {
    private static final int EXIT_RETAINED = 3;

    @Test
    public void firstEngineIsNotRetained() throws Exception {
        final List<String> cmd = new ArrayList<>();
        cmd.add(System.getProperty("java.home") + File.separator + "bin" + File.separator + "java");
        final String vmOptions = System.getProperty("test.fork.jvm.options");
        if (vmOptions != null) {
            for (final String option : vmOptions.split(" ")) {
                if (!option.isEmpty()) {
                    cmd.add(option);
                }
            }
        } else {
            cmd.add("-cp");
            cmd.add(System.getProperty("java.class.path"));
        }
        cmd.add(Child.class.getName());

        final File output = File.createTempFile("anon-installer-retention", ".txt");
        try {
            final Process process = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(output).start();
            final int exitCode = process.waitFor();
            assertEquals(exitCode, 0, exitCode == EXIT_RETAINED
                    ? "engine was still reachable after it was dropped"
                    : "child JVM failed: " + Files.readString(output.toPath()));
        } finally {
            output.delete();
        }
    }

    @Test
    public void setupFailureKeepsItsCauses() {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine("--anonymous-classes=true");
        try {
            engine.eval("1 + 1");
        } catch (final Exception e) {
            // The setup failed (JDK 17+): the reported failure must still carry the lookup's own cause.
            final StringBuilder chain = new StringBuilder();
            for (Throwable t = e; t != null; t = t.getCause()) {
                chain.append(t).append('\n');
            }
            if (!chain.toString().contains("defineAnonymousClass") || !chain.toString().contains("NoSuchMethodError")) {
                fail("setup failure lost its causes:\n" + chain);
            }
        }
        // No failure: the setup works on this JDK, and there is nothing to report.
    }

    public static final class Child {
        public static void main(final String[] args) throws Exception {
            final WeakReference<ScriptEngine> ref = runEngine();
            for (int i = 0; i < 100 && ref.get() != null; i++) {
                System.gc();
                Thread.sleep(10);
            }
            System.exit(ref.get() == null ? 0 : EXIT_RETAINED);
        }

        private static WeakReference<ScriptEngine> runEngine() throws Exception {
            final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
            // The program is longer than the anonymous class threshold (512 chars), so it compiles
            // through a named class loader. The short eval inside f() is the first compile to go
            // through the anonymous installer, so its setup runs with f() on the stack.
            final String padding = "/*" + "x".repeat(600) + "*/\n";
            engine.eval(padding + "function f() { return eval('1 + 1'); }\nf();");
            return new WeakReference<>(engine);
        }
    }
}
