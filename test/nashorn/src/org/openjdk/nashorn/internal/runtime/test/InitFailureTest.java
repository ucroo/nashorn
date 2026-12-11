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

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * @summary The anonymous class installer keeps a copy of its setup failure
 * without stack traces. Property: for any cause chain, including one that
 * loops back on itself, the copy has each distinct link's description, in
 * order, and no stack trace.
 */
@SuppressWarnings("javadoc")
public class InitFailureTest {
    @DataProvider
    public static Object[][] chains() {
        final long seed = Long.getLong("test.seed", System.nanoTime());
        final Random random = new Random(seed);
        final Object[][] chains = new Object[30][];
        for (int i = 0; i < chains.length; i++) {
            final int length = 1 + random.nextInt(8);
            // -1: the chain ends; otherwise the last link's cause is the link at this index.
            chains[i] = new Object[] { seed, length, random.nextBoolean() ? -1 : random.nextInt(length) };
        }
        return chains;
    }

    @Test(dataProvider = "chains")
    public void copyKeepsEachDistinctCause(final long seed, final int length, final int loopTo) throws Exception {
        final List<Throwable> links = new ArrayList<>();
        for (int i = 0; i < length; i++) {
            links.add(new IllegalStateException("link " + i));
        }
        for (int i = 0; i + 1 < length; i++) {
            links.get(i).initCause(links.get(i + 1));
        }
        if (loopTo >= 0 && loopTo < length - 1) {
            links.get(length - 1).initCause(links.get(loopTo));
        }

        final Throwable copy = initFailure(links.get(0));
        final List<String> copied = new ArrayList<>();
        for (Throwable t = copy; t != null; t = t.getCause()) {
            assertEquals(t.getStackTrace().length, 0, "seed " + seed);
            copied.add(t.getMessage());
            if (copied.size() > length) {
                break;
            }
        }
        final List<String> expected = new ArrayList<>();
        for (final Throwable link : links) {
            expected.add(link.toString());
        }
        assertEquals(copied, expected, "seed " + seed + ", length " + length + ", loop to " + loopTo);
    }

    private static Throwable initFailure(final Throwable t) throws Exception {
        final Class<?> type = Class.forName("org.openjdk.nashorn.internal.runtime.Context$AnonymousContextCodeInstaller$InitFailure");
        final Constructor<?> constructor = type.getDeclaredConstructor(Throwable.class);
        constructor.setAccessible(true);
        return (Throwable) constructor.newInstance(t);
    }
}
