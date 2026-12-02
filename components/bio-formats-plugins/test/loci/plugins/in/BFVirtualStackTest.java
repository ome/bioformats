/*
 * #%L
 * Bio-Formats Plugins for ImageJ: a collection of ImageJ plugins including the
 * Bio-Formats Importer, Bio-Formats Exporter, Bio-Formats Macro Extensions,
 * Data Browser and Stack Slicer.
 * %%
 * Copyright (C) 2006 - 2017 Open Microscopy Environment:
 *   - Board of Regents of the University of Wisconsin-Madison
 *   - Glencoe Software, Inc.
 *   - University of Dundee
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 2 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-2.0.html>.
 * #L%
 */

package loci.plugins.in;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import ij.process.ImageProcessor;

import loci.formats.in.FakeReader;
import loci.plugins.util.BFVirtualStack;

import org.testng.annotations.Test;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertTrue;

public class BFVirtualStackTest {

  @Test
  public void testSharedReaderKeepsSeriesDuringPlaneRead() throws Exception {
    CountDownLatch readingPlane = new CountDownLatch(1);
    CountDownLatch finishPlane = new CountDownLatch(1);
    FakeReader reader = new FakeReader() {
      @Override
      public int[] getZCTCoords(int index) {
        if (Thread.currentThread().getName().equals("test-plane-read")) {
          readingPlane.countDown();
          try {
            assertTrue(finishPlane.await(5, TimeUnit.SECONDS));
          }
          catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
          }
          assertEquals(getSeries(), 0, "The active plane still belongs to series 0");
        }
        return super.getZCTCoords(index);
      }
    };
    reader.setId("test&sizeX=20&sizeY=20&series=2.fake");
    try {
      BFVirtualStack first = new BFVirtualStack(reader.getCurrentFile(),
        reader, false, false, false);
      reader.setSeries(1);
      BFVirtualStack second = new BFVirtualStack(reader.getCurrentFile(),
        reader, false, false, false);

      FutureTask<ImageProcessor> plane = new FutureTask<>(() -> first.getProcessor(1));
      FutureTask<Integer> hover = new FutureTask<>(second::getWidth);
      Thread readTask = new Thread(plane, "test-plane-read");
      Thread hoverTask = new Thread(hover, "test-other-stack");
      readTask.start();
      try {
        assertTrue(readingPlane.await(5, TimeUnit.SECONDS));
        hoverTask.start();
        // The second stack either selected its series or is waiting for the
        // shared reader. Release the first read only after it has attempted this.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!hover.isDone() && hoverTask.getState() != Thread.State.BLOCKED &&
          System.nanoTime() < deadline)
        {
          Thread.sleep(1);
        }
        assertTrue(hover.isDone() || hoverTask.getState() == Thread.State.BLOCKED);
      }
      finally {
        finishPlane.countDown();
      }
      assertNotNull(plane.get(5, TimeUnit.SECONDS));
      assertEquals(hover.get(5, TimeUnit.SECONDS).intValue(), 20);
    }
    finally {
      reader.close();
    }
  }
}
