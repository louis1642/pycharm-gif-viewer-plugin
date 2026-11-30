// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Luigi Catello

import dev.local.gifviewer.GifFrameSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Decoder check, no IDE needed:
 *  1. decodes every frame sequentially and writes them as PNGs (compared against Pillow by compare_frames.py);
 *  2. seeks to every frame in shuffled order (exercising checkpoint restore + replay) and asserts the pixels
 *     match the sequential decode exactly.
 * Usage: java -cp build/classes test/DumpFrames.java <file.gif> <out-dir>
 */
public class DumpFrames {
  public static void main(String[] args) throws Exception {
    File gif = new File(args[0]);
    File out = new File(args[1]);
    out.mkdirs();
    try (GifFrameSource source = GifFrameSource.open(Files.readAllBytes(gif.toPath()))) {
      int n = source.frameCount();
      List<int[]> sequential = new ArrayList<>(n);
      for (int i = 0; i < n; i++) {
        BufferedImage frame = source.seek(i);
        sequential.add(frame.getRGB(0, 0, source.width(), source.height(), null, 0, source.width()));
        ImageIO.write(frame, "png", new File(out, String.format("frame_%04d.png", i)));
      }
      List<Integer> order = new ArrayList<>();
      for (int i = 0; i < n; i++) order.add(i);
      Collections.shuffle(order, new Random(42));
      order.add(0); order.add(n - 1); order.add(n - 1); order.add(0);  // wrap-around and repeated seeks
      int mismatches = 0;
      for (int i : order) {
        BufferedImage frame = source.seek(i);
        int[] pixels = frame.getRGB(0, 0, source.width(), source.height(), null, 0, source.width());
        if (!Arrays.equals(pixels, sequential.get(i))) mismatches++;
      }
      System.out.printf("%s: %dx%d, %d frames, total %d ms, delays[0]=%d ms, disposal[0]=%s, random-seek mismatches=%d%n",
                        gif.getName(), source.width(), source.height(), n, source.totalDurationMs(),
                        source.frame(0).delayMs(), source.frame(0).disposal(), mismatches);
      if (mismatches != 0) System.exit(1);
    }
  }
}
