// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Luigi Catello

package dev.local.gifviewer.selftest;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ApplicationStarter;
import com.intellij.openapi.application.ex.ApplicationEx;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.fileEditor.ex.FileEditorProviderManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

import javax.imageio.ImageIO;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Headless end-to-end check inside a real IDE:
 *   gifviewer-selftest <animated.gif> <other-animated.gif> <out-dir>
 * Verifies provider selection, playback, pause/step keys and reload-on-change, and renders PNG snapshots.
 */
public final class SelfTestStarter implements ApplicationStarter {
  private static final Pattern FRAME = Pattern.compile("Frame (\\d+) / (\\d+)");
  private int failures;

  @Override
  public void main(@NotNull List<String> args) {
    // The platform calls main() on the EDT while holding the write-intent lock, so nothing that needs a write
    // action (e.g. a VFS refresh) can run until main() returns. Run the test on its own thread, return at once,
    // and let that thread end the process.
    Thread worker = new Thread(() -> {
      try {
        run(args.subList(1, args.size()));
      }
      catch (Throwable t) {
        t.printStackTrace(System.out);
        failures++;
      }
      System.out.println(failures == 0 ? "SELFTEST PASSED" : "SELFTEST FAILED (" + failures + ")");
      System.out.flush();
      int code = failures == 0 ? 0 : 1;
      // Exit normally so the IDE performs its forced on-exit save: run_selftest.sh then checks that the update
      // repository and update source reached the settings files. halt() is only a fallback if exit hangs.
      SwingUtilities.invokeLater(() -> ((ApplicationEx) ApplicationManager.getApplication())
        .exit(ApplicationEx.FORCE_EXIT | ApplicationEx.EXIT_CONFIRMED | ApplicationEx.SAVE, code));
      try {
        Thread.sleep(60_000);
      }
      catch (InterruptedException ignored) {
      }
      System.out.println("IDE did not exit in time; halting");
      Runtime.getRuntime().halt(code);
    }, "gifviewer-selftest");
    worker.setDaemon(true);
    worker.start();
  }

  @Override
  public boolean isHeadless() {
    return true;
  }

  private void run(List<String> args) throws Exception {
    System.out.println("starter thread: " + Thread.currentThread().getName() + ", EDT=" + SwingUtilities.isEventDispatchThread());
    Path out = Path.of(args.get(2));
    Files.createDirectories(out);
    Path work = out.resolve("viewed.gif");
    Files.copy(Path.of(args.get(0)), work, StandardCopyOption.REPLACE_EXISTING);

    VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(work);
    check(file != null, "virtual file found");
    Project project = ProjectManager.getInstance().getDefaultProject();

    List<FileEditorProvider> providers = ApplicationManager.getApplication().runReadAction(
      (com.intellij.openapi.util.Computable<List<FileEditorProvider>>) () ->
        FileEditorProviderManager.getInstance().getProviderList(project, file));
    System.out.println("providers for .gif: " + providers.stream().map(FileEditorProvider::getEditorTypeId).toList());
    check(providers.size() == 1 && providers.get(0).getEditorTypeId().equals("dev.local.gifviewer"),
          "only the GIF viewer is offered (built-in image viewer hidden)");

    AtomicReference<FileEditor> editorRef = new AtomicReference<>();
    edt(() -> {
      FileEditor editor = providers.get(0).createEditor(project, file);
      editorRef.set(editor);
      JComponent c = editor.getComponent();
      c.setSize(1200, 460);
      layout(c);
    });
    FileEditor editor = editorRef.get();
    JComponent root = editor.getComponent();
    checkUpdateSource();

    int[] first = waitForFrame(root, 20_000);
    check(first != null, "decoded and showing a frame");
    snapshot(root, out.resolve("snapshot_1.png"));
    Thread.sleep(700);
    int[] later = frameOf(root);
    System.out.println("frame after 700 ms: " + later[0] + " (was " + first[0] + ")");
    check(later[0] != first[0], "animation advances while playing");
    snapshot(root, out.resolve("snapshot_2.png"));

    checkLayoutStableWhilePlaying(root);

    JComponent view = edtGet(editor::getPreferredFocusedComponent);
    key(view, "gif.toggle");
    int[] paused = frameOf(root);
    Thread.sleep(500);
    check(frameOf(root)[0] == paused[0] && statusText(root).startsWith("Paused"), "Space pauses playback");
    key(view, "gif.next");
    check(frameOf(root)[0] == paused[0] % paused[1] + 1, "Right arrow steps one frame");
    key(view, "gif.prev");
    key(view, "gif.prev");
    // Status numbers are 1-based: from displayed frame p, +1 then -2 lands on index (p - 2) mod n, shown as that + 1.
    int expectedPrev = ((paused[0] - 2) % paused[1] + paused[1]) % paused[1] + 1;
    check(frameOf(root)[0] == expectedPrev, "Left arrow steps back (with wrap-around)");
    // Step back across frame 1 to check wrap-around explicitly.
    key(view, "gif.first");
    key(view, "gif.prev");
    check(frameOf(root)[0] == paused[1], "Left arrow on the first frame wraps to the last");
    key(view, "gif.toggle");
    check(!statusText(root).startsWith("Paused"), "Space resumes playback");

    // Overwrite the file on disk with a different GIF: the editor must reload by itself.
    Files.copy(Path.of(args.get(1)), work, StandardCopyOption.REPLACE_EXISTING);
    int expectedFrames = countFrames(Path.of(args.get(1)));
    // Asynchronous refresh: a synchronous one from this thread would wait for a write lock the EDT holds.
    file.refresh(true, false);
    long deadline = System.currentTimeMillis() + 20_000;
    int[] now = frameOf(root);
    while (System.currentTimeMillis() < deadline && (now == null || now[1] != expectedFrames)) {
      Thread.sleep(100);
      now = frameOf(root);
    }
    System.out.println("after overwrite: " + statusText(root));
    check(now != null && now[1] == expectedFrames, "reloads when the file changes on disk");
    if (now == null || now[1] != expectedFrames) dumpPluginThreads();
    snapshot(root, out.resolve("snapshot_3_reloaded.png"));

    edt(() -> Disposer.dispose(editor));
    System.out.println("final status: " + statusText(root));
  }

  /**
   * Regression test for the "jittery" bug: the status text's width (which changes with the frame number) leaked
   * into the editor's minimum size, so in a split editor the IDE moved the divider on every frame, resizing the
   * image. Lay the editor out narrower than its status text and require the minimum size and every component's
   * bounds to stay identical across frames.
   */
  private void checkLayoutStableWhilePlaying(JComponent root) throws Exception {
    java.util.Set<String> layouts = new java.util.LinkedHashSet<>();
    java.util.Set<java.awt.Dimension> minimumSizes = new java.util.LinkedHashSet<>();
    java.util.Set<String> frames = new java.util.HashSet<>();
    edt(() -> {
      root.setSize(420, 300);
      root.validate();
      layout(root);
    });
    long deadline = System.currentTimeMillis() + 2_000;
    while (System.currentTimeMillis() < deadline) {
      String sample = edtGet(() -> {
        root.validate();
        layout(root);
        minimumSizes.add(new java.awt.Dimension(root.getMinimumSize().width, root.getMinimumSize().height));
        StringBuilder labels = new StringBuilder();
        collectLabels(root, labels);
        StringBuilder sb = new StringBuilder();
        describeBounds(root, root, sb);
        return labels.toString().replace('\n', ' ') + "\n" + sb;
      });
      int split = sample.indexOf('\n');
      frames.add(sample.substring(0, split));
      layouts.add(sample.substring(split + 1));
      Thread.sleep(15);
    }
    System.out.println("layout check: " + frames.size() + " distinct frames, " + layouts.size()
                       + " distinct layouts, minimum sizes " + minimumSizes);
    check(frames.size() > 5, "layout check saw the animation play");
    check(minimumSizes.size() == 1, "editor minimum size is constant while playing");
    check(minimumSizes.stream().allMatch(d -> d.width <= 200), "editor minimum width does not follow the status text");
    check(layouts.size() == 1, "no component moves or resizes while playing (narrow editor)");
  }

  private static void describeBounds(Component c, Component root, StringBuilder sb) {
    if (!c.isVisible()) return;
    java.awt.Rectangle r = SwingUtilities.convertRectangle(c.getParent() == null ? c : c.getParent(), c.getBounds(), root);
    sb.append(c.getClass().getName()).append(r).append('\n');
    if (c instanceof Container container) for (Component child : container.getComponents()) describeBounds(child, root, sb);
  }

  /** Opening the editor must have registered the GitHub repository and made it the plugin's update source. */
  private void checkUpdateSource() throws Exception {
    String url = dev.local.gifviewer.UpdateSourceSetup.REPOSITORY_URL;
    var settings = com.intellij.openapi.updateSettings.impl.UpdateSettings.getInstance();
    check(settings.getStoredPluginHosts().contains(url), "GitHub update repository added to custom plugin repositories");

    var id = com.intellij.openapi.extensions.PluginId.getId("dev.local.gifviewer");
    var service = com.intellij.openapi.updateSettings.impl.PluginUpdateSourceService.getInstance();
    var source = service.getPluginUpdateSourceId(id);
    System.out.println("update source: " + (source == null ? null : source.getPresentableName()));
    var descriptor = com.intellij.ide.plugins.PluginManagerCore.getPlugin(id);
    check(descriptor != null && !service.isMissingPluginUpdateSource(descriptor), "plugin has an update source");
    check(source != null && source.getPresentableName().contains("github.com"), "update source is the GitHub repository");

    // Persistence is checked by run_selftest.sh after the IDE has exited (these components are saved on exit).
  }

  private static int countFrames(Path gif) throws Exception {
    try (var source = dev.local.gifviewer.GifFrameSource.open(Files.readAllBytes(gif))) {
      return source.frameCount();
    }
  }

  private static void dumpPluginThreads() {
    Thread.getAllStackTraces().forEach((thread, stack) -> {
      boolean ours = java.util.Arrays.stream(stack).anyMatch(e -> e.getClassName().startsWith("dev.local.gifviewer.Gif"));
      if (!ours && !thread.getName().startsWith("AWT-EventQueue")) return;
      System.out.println("THREAD " + thread.getName() + " " + thread.getState());
      for (int i = 0; i < Math.min(stack.length, 25); i++) System.out.println("THREAD   at " + stack[i]);
    });
  }

  private void check(boolean ok, String what) {
    System.out.println((ok ? "PASS  " : "FAIL  ") + what);
    if (!ok) failures++;
  }

  private static void key(JComponent view, String id) throws Exception {
    edt(() -> {
      Action action = view.getActionMap().get(id);
      action.actionPerformed(new ActionEvent(view, ActionEvent.ACTION_PERFORMED, id));
    });
  }

  private static int[] waitForFrame(JComponent root, long timeoutMs) throws Exception {
    long deadline = System.currentTimeMillis() + timeoutMs;
    while (System.currentTimeMillis() < deadline) {
      int[] f = frameOf(root);
      if (f != null) return f;
      Thread.sleep(100);
    }
    System.out.println("status was: " + statusText(root));
    return null;
  }

  private static int[] frameOf(JComponent root) throws Exception {
    Matcher m = FRAME.matcher(statusText(root));
    return m.find() ? new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))} : null;
  }

  private static String statusText(JComponent root) throws Exception {
    return edtGet(() -> {
      StringBuilder sb = new StringBuilder();
      collectLabels(root, sb);
      return sb.toString();
    });
  }

  private static void collectLabels(Component c, StringBuilder sb) {
    if (c instanceof JLabel label && label.getText() != null &&
        (label.getText().contains("Frame") || label.getText().contains("Loading") || label.getText().contains("error"))) {
      sb.append(label.getText());
    }
    if (c instanceof Container container) for (Component child : container.getComponents()) collectLabels(child, sb);
  }

  private static void snapshot(JComponent root, Path png) throws Exception {
    edt(() -> {
      layout(root);
      BufferedImage image = new BufferedImage(root.getWidth(), root.getHeight(), BufferedImage.TYPE_INT_ARGB);
      Graphics2D g = image.createGraphics();
      root.printAll(g);
      g.dispose();
      try {
        ImageIO.write(image, "png", png.toFile());
      }
      catch (java.io.IOException e) {
        throw new RuntimeException(e);
      }
    });
    System.out.println("snapshot: " + png);
  }

  private static void layout(Component c) {
    if (c instanceof Container container) {
      container.doLayout();
      for (Component child : container.getComponents()) layout(child);
    }
  }

  private static void edt(Runnable r) throws Exception {
    if (SwingUtilities.isEventDispatchThread()) r.run(); else SwingUtilities.invokeAndWait(r);
  }

  private static <T> T edtGet(java.util.function.Supplier<T> s) throws Exception {
    AtomicReference<T> ref = new AtomicReference<>();
    edt(() -> ref.set(s.get()));
    return ref.get();
  }
}
