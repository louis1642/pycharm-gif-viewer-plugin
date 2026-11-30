// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Luigi Catello

package dev.local.gifviewer;

import org.w3c.dom.Node;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Decodes an animated GIF into fully composited frames (honouring frame offsets, transparency and all
 * disposal methods) with bounded memory.
 *
 * <p>Only one live canvas is kept, plus a snapshot of the canvas every {@code checkpointInterval} frames,
 * chosen so that snapshots stay under {@link #CHECKPOINT_BUDGET_BYTES}. Playing forward decodes one frame
 * per step; jumping to an arbitrary frame restores the nearest earlier snapshot and decodes at most
 * {@code checkpointInterval - 1} frames.
 *
 * <p>Not thread-safe: confine an instance to one thread at a time (built on a pooled thread, then used on the EDT).
 */
public final class GifFrameSource implements AutoCloseable {
  static final long CHECKPOINT_BUDGET_BYTES = 64L * 1024 * 1024;
  private static final String GIF_IMAGE_FORMAT = "javax_imageio_gif_image_1.0";
  private static final String GIF_STREAM_FORMAT = "javax_imageio_gif_stream_1.0";
  /** Browsers treat delays of 0 or 10 ms as 100 ms; matching them keeps playback speed familiar. */
  private static final int MIN_DELAY_MS = 20;
  private static final int DEFAULT_DELAY_MS = 100;

  enum Disposal { NONE, KEEP, BACKGROUND, PREVIOUS }

  public record FrameInfo(int x, int y, int width, int height, int delayMs, Disposal disposal) { }

  private record Checkpoint(int[] canvas, int[] restoreSnapshot) { }

  private final ImageInputStream input;
  private final ImageReader reader;
  private final int width;
  private final int height;
  private final List<FrameInfo> frames;
  private final int checkpointInterval;
  private final Checkpoint[] checkpoints;
  private final long totalDurationMs;

  private final BufferedImage canvas;
  private final int[] canvasPixels;
  /** Canvas as it was before the current frame was drawn; set only when that frame's disposal is PREVIOUS. */
  private int[] restoreSnapshot;
  private int current = -1;

  private GifFrameSource(ImageInputStream input, ImageReader reader) throws IOException {
    this.input = input;
    this.reader = reader;

    int frameCount = reader.getNumImages(true);
    if (frameCount <= 0) throw new IOException("GIF contains no frames");

    List<FrameInfo> infos = new ArrayList<>(frameCount);
    int maxRight = 0;
    int maxBottom = 0;
    long total = 0;
    for (int i = 0; i < frameCount; i++) {
      FrameInfo info = readFrameInfo(reader.getImageMetadata(i), reader, i);
      infos.add(info);
      maxRight = Math.max(maxRight, info.x + info.width);
      maxBottom = Math.max(maxBottom, info.y + info.height);
      total += info.delayMs;
    }
    this.frames = List.copyOf(infos);
    this.totalDurationMs = total;

    int[] screen = readLogicalScreenSize(reader.getStreamMetadata());
    this.width = screen != null && screen[0] > 0 ? screen[0] : maxRight;
    this.height = screen != null && screen[1] > 0 ? screen[1] : maxBottom;
    if (width <= 0 || height <= 0) throw new IOException("GIF has an empty logical screen");

    this.canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    this.canvasPixels = ((DataBufferInt) canvas.getRaster().getDataBuffer()).getData();

    long frameBytes = 4L * width * height;
    long slots = Math.max(1, CHECKPOINT_BUDGET_BYTES / frameBytes);
    this.checkpointInterval = (int) Math.max(1, (frameCount + slots - 1) / slots);
    this.checkpoints = new Checkpoint[(frameCount + checkpointInterval - 1) / checkpointInterval];

    // One full decoding pass: validates every frame up front and records the snapshots.
    for (int i = 0; i < frameCount; i++) {
      renderNext();
      if (i % checkpointInterval == 0) {
        checkpoints[i / checkpointInterval] =
          new Checkpoint(canvasPixels.clone(), restoreSnapshot == null ? null : restoreSnapshot.clone());
      }
    }
  }

  /** Decodes {@code bytes}; throws if the data is not a GIF the JDK decoder can read. */
  public static GifFrameSource open(byte[] bytes) throws IOException {
    ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes));
    if (input == null) throw new IOException("Cannot create an image stream");
    ImageReader reader = null;
    try {
      reader = findGifReader(input);
      reader.setInput(input, false, false);
      return new GifFrameSource(input, reader);
    }
    catch (IOException | RuntimeException e) {
      if (reader != null) reader.dispose();
      input.close();
      throw e;
    }
  }

  private static ImageReader findGifReader(ImageInputStream input) throws IOException {
    ImageReader fallback = null;
    Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
    while (readers.hasNext()) {
      ImageReader candidate = readers.next();
      // Prefer the JDK reader: its metadata tree is the one this class parses.
      if (GIF_IMAGE_FORMAT.equals(candidate.getOriginatingProvider().getNativeImageMetadataFormatName())) {
        if (fallback != null) fallback.dispose();
        return candidate;
      }
      if (fallback == null) fallback = candidate; else candidate.dispose();
    }
    if (fallback != null) fallback.dispose();
    throw new IOException("No GIF decoder with standard GIF metadata is available");
  }

  public int width() { return width; }
  public int height() { return height; }
  public int frameCount() { return frames.size(); }
  public FrameInfo frame(int index) { return frames.get(index); }
  public long totalDurationMs() { return totalDurationMs; }
  public int currentIndex() { return current; }
  int checkpointInterval() { return checkpointInterval; }

  /**
   * Makes {@code index} the current frame and returns the shared canvas holding it. The returned image is
   * overwritten by the next call; copy it if it must outlive that.
   */
  public BufferedImage seek(int index) throws IOException {
    if (index < 0 || index >= frames.size()) throw new IndexOutOfBoundsException(index);
    if (index == current) return canvas;
    int checkpointFrame = (index / checkpointInterval) * checkpointInterval;
    if (current < checkpointFrame || current > index) {
      Checkpoint checkpoint = checkpoints[index / checkpointInterval];
      System.arraycopy(checkpoint.canvas, 0, canvasPixels, 0, canvasPixels.length);
      restoreSnapshot = checkpoint.restoreSnapshot == null ? null : checkpoint.restoreSnapshot.clone();
      current = checkpointFrame;
    }
    while (current < index) renderNext();
    return canvas;
  }

  private void renderNext() throws IOException {
    if (current >= 0) disposeFrame(frames.get(current));
    int next = current + 1;
    FrameInfo info = frames.get(next);
    // "Restore to previous" on the first frame has nothing to restore to; like Pillow (whose GIF writer relies
    // on it when encoding later frames as deltas), treat it as "keep". A null snapshot makes disposal a no-op.
    restoreSnapshot = info.disposal == Disposal.PREVIOUS && next > 0 ? canvasPixels.clone() : null;

    BufferedImage image = reader.read(next);
    Graphics2D g = canvas.createGraphics();
    try {
      g.setComposite(AlphaComposite.SrcOver);
      g.drawImage(image, info.x, info.y, null);
    }
    finally {
      g.dispose();
    }
    current = next;
  }

  private void disposeFrame(FrameInfo info) {
    switch (info.disposal) {
      case BACKGROUND -> {
        // Like browsers, restore to transparent rather than to the (usually ignored) background colour.
        Graphics2D g = canvas.createGraphics();
        try {
          g.setComposite(AlphaComposite.Clear);
          g.fillRect(info.x, info.y, info.width, info.height);
        }
        finally {
          g.dispose();
        }
      }
      case PREVIOUS -> {
        if (restoreSnapshot != null) System.arraycopy(restoreSnapshot, 0, canvasPixels, 0, canvasPixels.length);
      }
      case NONE, KEEP -> { }
    }
  }

  private static FrameInfo readFrameInfo(IIOMetadata metadata, ImageReader reader, int index) throws IOException {
    Node root = metadata.getAsTree(GIF_IMAGE_FORMAT);
    int x = 0, y = 0, w = -1, h = -1;
    int delayMs = DEFAULT_DELAY_MS;
    Disposal disposal = Disposal.NONE;
    for (Node child = root.getFirstChild(); child != null; child = child.getNextSibling()) {
      switch (child.getNodeName()) {
        case "ImageDescriptor" -> {
          x = intAttribute(child, "imageLeftPosition", 0);
          y = intAttribute(child, "imageTopPosition", 0);
          w = intAttribute(child, "imageWidth", -1);
          h = intAttribute(child, "imageHeight", -1);
        }
        case "GraphicControlExtension" -> {
          int centiseconds = intAttribute(child, "delayTime", -1);
          if (centiseconds >= 0) delayMs = centiseconds * 10;
          disposal = switch (stringAttribute(child, "disposalMethod")) {
            case "doNotDispose" -> Disposal.KEEP;
            case "restoreToBackgroundColor" -> Disposal.BACKGROUND;
            case "restoreToPrevious" -> Disposal.PREVIOUS;
            default -> Disposal.NONE;
          };
        }
        default -> { }
      }
    }
    if (w < 0) w = reader.getWidth(index);
    if (h < 0) h = reader.getHeight(index);
    if (delayMs < MIN_DELAY_MS) delayMs = DEFAULT_DELAY_MS;
    return new FrameInfo(x, y, w, h, delayMs, disposal);
  }

  private static int[] readLogicalScreenSize(IIOMetadata streamMetadata) {
    if (streamMetadata == null) return null;
    try {
      Node root = streamMetadata.getAsTree(GIF_STREAM_FORMAT);
      for (Node child = root.getFirstChild(); child != null; child = child.getNextSibling()) {
        if ("LogicalScreenDescriptor".equals(child.getNodeName())) {
          return new int[]{intAttribute(child, "logicalScreenWidth", -1), intAttribute(child, "logicalScreenHeight", -1)};
        }
      }
    }
    catch (IllegalArgumentException ignored) {
      // Reader without the standard stream format: fall back to the frame bounds.
    }
    return null;
  }

  private static String stringAttribute(Node node, String name) {
    Node attribute = node.getAttributes() == null ? null : node.getAttributes().getNamedItem(name);
    return attribute == null ? "" : attribute.getNodeValue();
  }

  private static int intAttribute(Node node, String name, int fallback) {
    try {
      return Integer.parseInt(stringAttribute(node, name));
    }
    catch (NumberFormatException e) {
      return fallback;
    }
  }

  @Override
  public void close() {
    reader.dispose();
    try {
      input.close();
    }
    catch (IOException ignored) {
    }
  }
}
