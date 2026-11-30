// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Luigi Catello

package dev.local.gifviewer;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.Separator;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.DumbAwareToggleAction;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.NotNull;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/** Editor component: toolbar + scrollable animated image + status line. All state is EDT-confined. */
final class GifViewerPanel extends JPanel implements Disposable {
  private static final Logger LOG = Logger.getInstance(GifViewerPanel.class);
  private static final double ZOOM_STEP = 1.25;
  private static final double MIN_ZOOM = 0.05;
  private static final double MAX_ZOOM = 32;
  private static final double[] SPEEDS = {0.25, 0.5, 1, 2, 4};

  private final VirtualFile file;
  private final ImageView view = new ImageView();
  private final JBScrollPane scrollPane = new JBScrollPane(view);
  private final JBLabel status = new JBLabel();
  private final ComboBox<String> speedBox = new ComboBox<>();
  private final Timer timer = new Timer(0, e -> advance());
  private final JPanel content = new JPanel(new BorderLayout());

  private GifFrameSource source;
  private BufferedImage frameImage;
  private int frameIndex;
  private boolean playing = true;
  private boolean visibleInEditor = true;
  private boolean fitToWindow = true;
  private double zoom = 1;
  private double speed = 1;
  private long loadGeneration;
  private boolean disposed;

  GifViewerPanel(@NotNull VirtualFile file) {
    super(new BorderLayout());
    this.file = file;
    timer.setRepeats(false);

    DefaultActionGroup group = new DefaultActionGroup();
    group.add(new PlayPauseAction());
    group.add(new FrameAction("First Frame", AllIcons.Actions.Play_first, () -> showFrame(0, true)));
    group.add(new FrameAction("Previous Frame (←)", AllIcons.Actions.Play_back, () -> step(-1)));
    group.add(new FrameAction("Next Frame (→)", AllIcons.Actions.Play_forward, () -> step(1)));
    group.add(Separator.getInstance());
    group.add(new ZoomAction("Zoom In (Cmd/Ctrl + Wheel)", AllIcons.General.ZoomIn, () -> setZoom(effectiveZoom() * ZOOM_STEP)));
    group.add(new ZoomAction("Zoom Out (Cmd/Ctrl + Wheel)", AllIcons.General.ZoomOut, () -> setZoom(effectiveZoom() / ZOOM_STEP)));
    group.add(new ZoomAction("Actual Size", AllIcons.General.ActualZoom, () -> setZoom(1)));
    group.add(new ZoomAction("Fit to Window", AllIcons.General.FitContent, this::fitToWindow));
    ActionToolbar toolbar = ActionManager.getInstance().createActionToolbar("AnimatedGifViewer", group, true);
    toolbar.setTargetComponent(this);

    for (double s : SPEEDS) speedBox.addItem(formatSpeed(s));
    speedBox.setSelectedItem(formatSpeed(1));
    speedBox.setToolTipText("Playback speed");
    speedBox.addActionListener(e -> {
      speed = SPEEDS[Math.max(0, speedBox.getSelectedIndex())];
      if (playing) schedule();
    });

    JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0));
    right.setOpaque(false);
    right.add(status);
    right.add(speedBox);

    JPanel top = new JPanel(new BorderLayout());
    top.add(toolbar.getComponent(), BorderLayout.WEST);
    top.add(right, BorderLayout.EAST);
    top.setBorder(BorderFactory.createCompoundBorder(JBUI.Borders.customLineBottom(JBUI.CurrentTheme.Editor.BORDER_COLOR),
                                                     JBUI.Borders.emptyRight(6)));

    scrollPane.setBorder(JBUI.Borders.empty());
    scrollPane.getViewport().setBackground(UIUtil.getPanelBackground());
    scrollPane.getViewport().addComponentListener(new ComponentAdapter() {
      @Override public void componentResized(ComponentEvent e) {
        if (fitToWindow) refreshZoom();
      }
    });
    content.add(scrollPane, BorderLayout.CENTER);

    add(top, BorderLayout.NORTH);
    add(content, BorderLayout.CENTER);
    installInputHandling();

    ApplicationManager.getApplication().getMessageBus().connect(this)
      .subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
        @Override public void after(@NotNull List<? extends @NotNull VFileEvent> events) {
          for (VFileEvent event : events) {
            if (event instanceof VFileContentChangeEvent && file.equals(event.getFile())) {
              load();
              return;
            }
          }
        }
      });

    load();
  }

  JComponent getPreferredFocusedComponent() {
    return view;
  }

  void onShown() {
    visibleInEditor = true;
    if (playing) schedule();
  }

  void onHidden() {
    visibleInEditor = false;
    timer.stop();
  }

  // ---------------------------------------------------------------- loading

  private void load() {
    long generation = ++loadGeneration;
    timer.stop();
    if (source == null) status.setText("Loading…");
    ApplicationManager.getApplication().executeOnPooledThread(() -> {
      byte[] bytes;
      try {
        bytes = file.contentsToByteArray();
      }
      catch (IOException e) {
        SwingUtilities.invokeLater(() -> {
          if (!disposed && generation == loadGeneration) showError("Cannot read file: " + e.getMessage());
        });
        return;
      }
      GifFrameSource decoded;
      Exception failure = null;
      try {
        decoded = GifFrameSource.open(bytes);
      }
      catch (Exception | OutOfMemoryError e) {
        decoded = null;
        failure = e instanceof Exception ex ? ex : new IOException(e);
      }
      GifFrameSource result = decoded;
      Exception error = failure;
      SwingUtilities.invokeLater(() -> {
        if (disposed || generation != loadGeneration) {
          if (result != null) result.close();
          return;
        }
        if (result != null) install(result, bytes.length);
        else installFallback(bytes, error);
      });
    });
  }

  private void install(GifFrameSource newSource, long fileSize) {
    int keepFrame = source == null ? 0 : Math.min(frameIndex, newSource.frameCount() - 1);
    if (source != null) source.close();
    source = newSource;
    fileSizeText = StringUtil.formatFileSize(fileSize);
    setContent(scrollPane);
    if (source.frameCount() == 1) playing = false;
    showFrame(keepFrame, false);
    refreshZoom();
    if (playing) schedule();
  }

  /** The JDK decoder rejected the file: let AWT's own (animating, but uncontrollable) GIF renderer try. */
  private void installFallback(byte[] bytes, Exception error) {
    LOG.warn("Falling back to the AWT GIF renderer for " + file.getPath(), error);
    if (source != null) source.close();
    source = null;
    frameImage = null;
    JLabel label = new JLabel(new ImageIcon(bytes), SwingConstants.CENTER);
    setContent(new JBScrollPane(label));
    status.setText("Basic playback only (decoder error: " + error.getMessage() + ")");
  }

  private void showError(String message) {
    timer.stop();
    JBLabel label = new JBLabel(message, SwingConstants.CENTER);
    label.setForeground(UIUtil.getErrorForeground());
    setContent(label);
    status.setText("");
  }

  private void setContent(JComponent component) {
    content.removeAll();
    content.add(component, BorderLayout.CENTER);
    content.revalidate();
    content.repaint();
  }

  // ---------------------------------------------------------------- playback

  private void schedule() {
    timer.stop();
    if (source == null || !playing || !visibleInEditor || disposed || source.frameCount() < 2) return;
    int delay = (int) Math.max(1, Math.round(source.frame(frameIndex).delayMs() / speed));
    timer.setInitialDelay(delay);
    timer.start();
  }

  private void advance() {
    if (source == null) return;
    showFrame((frameIndex + 1) % source.frameCount(), false);
    schedule();
  }

  private void step(int delta) {
    if (source == null) return;
    int count = source.frameCount();
    showFrame(((frameIndex + delta) % count + count) % count, true);
  }

  private void showFrame(int index, boolean pause) {
    if (source == null) return;
    if (pause) setPlaying(false);
    try {
      frameImage = source.seek(index);
      frameIndex = index;
    }
    catch (IOException | RuntimeException e) {
      LOG.warn("Cannot decode frame " + index + " of " + file.getPath(), e);
      setPlaying(false);
    }
    view.repaint();
    updateStatus();
  }

  private void setPlaying(boolean value) {
    playing = value && source != null && source.frameCount() > 1;
    if (playing) schedule(); else timer.stop();
    updateStatus();
  }

  // ---------------------------------------------------------------- zoom

  private double effectiveZoom() {
    if (!fitToWindow || source == null) return zoom;
    Dimension viewport = scrollPane.getViewport().getExtentSize();
    if (viewport.width <= 0 || viewport.height <= 0) return 1;
    double fit = Math.min((double) viewport.width / source.width(), (double) viewport.height / source.height());
    return Math.min(1, fit);  // shrink large GIFs to fit, never blow small ones up
  }

  private void setZoom(double value) {
    fitToWindow = false;
    zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, value));
    refreshZoom();
  }

  private void fitToWindow() {
    fitToWindow = true;
    refreshZoom();
  }

  private void zoomAround(double factor, java.awt.Point anchor) {
    if (source == null) return;
    Rectangle visible = view.getVisibleRect();
    double old = effectiveZoom();
    setZoom(old * factor);
    double ratio = effectiveZoom() / old;
    Rectangle target = new Rectangle((int) Math.round(anchor.x * ratio - (anchor.x - visible.x)),
                                     (int) Math.round(anchor.y * ratio - (anchor.y - visible.y)),
                                     visible.width, visible.height);
    SwingUtilities.invokeLater(() -> view.scrollRectToVisible(target));
  }

  private void refreshZoom() {
    view.revalidate();
    view.repaint();
    updateStatus();
  }

  // ---------------------------------------------------------------- status & input

  private String fileSizeText = "";

  private void updateStatus() {
    if (source == null) return;
    GifFrameSource.FrameInfo info = source.frame(frameIndex);
    String state = source.frameCount() < 2 ? "" : (playing ? "" : "Paused · ");
    status.setText(String.format(Locale.ROOT, "%sFrame %d / %d · %d ms · %d × %d · %.1f s · %s · %d%%",
                                 state, frameIndex + 1, source.frameCount(), info.delayMs(),
                                 source.width(), source.height(), source.totalDurationMs() / 1000.0,
                                 fileSizeText, Math.round(effectiveZoom() * 100)));
  }

  private void installInputHandling() {
    view.setFocusable(true);
    bind(KeyEvent.VK_SPACE, "gif.toggle", () -> setPlaying(!playing));
    bind(KeyEvent.VK_LEFT, "gif.prev", () -> step(-1));
    bind(KeyEvent.VK_RIGHT, "gif.next", () -> step(1));
    bind(KeyEvent.VK_HOME, "gif.first", () -> showFrame(0, true));

    view.addMouseListener(new MouseAdapter() {
      @Override public void mousePressed(MouseEvent e) {
        view.requestFocusInWindow();
      }
    });
    view.addMouseWheelListener(e -> {
      boolean zoomGesture = (e.getModifiersEx() & (InputEvent.META_DOWN_MASK | InputEvent.CTRL_DOWN_MASK)) != 0;
      if (zoomGesture) {
        double rotation = e.getPreciseWheelRotation();
        if (rotation != 0) zoomAround(Math.pow(ZOOM_STEP, -rotation), e.getPoint());
        e.consume();
      }
      else {
        // A wheel listener on the child swallows scrolling; hand plain scrolling back to the scroll pane.
        scrollPane.dispatchEvent(SwingUtilities.convertMouseEvent(view, e, scrollPane));
      }
    });
  }

  private void bind(int keyCode, String id, Runnable action) {
    view.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(keyCode, 0), id);
    view.getActionMap().put(id, new AbstractAction() {
      @Override public void actionPerformed(ActionEvent e) {
        action.run();
      }
    });
  }

  private static String formatSpeed(double s) {
    return (s == Math.rint(s) ? String.valueOf((int) s) : String.valueOf(s)) + "×";
  }

  @Override
  public void dispose() {
    disposed = true;
    timer.stop();
    if (source != null) source.close();
    source = null;
    frameImage = null;
  }

  // ---------------------------------------------------------------- inner classes

  /** Paints the current frame scaled and centred; its preferred size drives the scroll bars. */
  private final class ImageView extends JComponent {
    @Override
    public Dimension getPreferredSize() {
      if (source == null) return new Dimension(0, 0);
      double z = effectiveZoom();
      return new Dimension((int) Math.ceil(source.width() * z), (int) Math.ceil(source.height() * z));
    }

    @Override
    protected void paintComponent(Graphics graphics) {
      Graphics2D g = (Graphics2D) graphics.create();
      try {
        g.setColor(UIUtil.getPanelBackground());
        g.fillRect(0, 0, getWidth(), getHeight());
        if (frameImage == null || source == null) return;
        double z = effectiveZoom();
        int w = (int) Math.round(source.width() * z);
        int h = (int) Math.round(source.height() * z);
        int x = Math.max(0, (getWidth() - w) / 2);
        int y = Math.max(0, (getHeight() - h) / 2);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                           z >= 1 ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
                                  : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(frameImage, x, y, w, h, null);
      }
      finally {
        g.dispose();
      }
    }
  }

  private final class PlayPauseAction extends DumbAwareToggleAction {
    PlayPauseAction() {
      super("Play / Pause (Space)", null, AllIcons.Actions.Execute);
    }

    @Override public boolean isSelected(@NotNull AnActionEvent e) { return playing; }

    @Override public void setSelected(@NotNull AnActionEvent e, boolean state) { setPlaying(state); }

    @Override
    public void update(@NotNull AnActionEvent e) {
      super.update(e);
      e.getPresentation().setIcon(playing ? AllIcons.Actions.Pause : AllIcons.Actions.Execute);
      e.getPresentation().setText(playing ? "Pause (Space)" : "Play (Space)");
      e.getPresentation().setEnabled(source != null && source.frameCount() > 1);
    }

    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }
  }

  private final class FrameAction extends DumbAwareAction {
    private final Runnable action;

    FrameAction(String text, Icon icon, Runnable action) {
      super(text, null, icon);
      this.action = action;
    }

    @Override public void actionPerformed(@NotNull AnActionEvent e) { action.run(); }

    @Override public void update(@NotNull AnActionEvent e) {
      e.getPresentation().setEnabled(source != null && source.frameCount() > 1);
    }

    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }
  }

  private final class ZoomAction extends DumbAwareAction {
    private final Runnable action;

    ZoomAction(String text, Icon icon, Runnable action) {
      super(text, null, icon);
      this.action = action;
    }

    @Override public void actionPerformed(@NotNull AnActionEvent e) { action.run(); }

    @Override public void update(@NotNull AnActionEvent e) { e.getPresentation().setEnabled(source != null); }

    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }
  }
}
