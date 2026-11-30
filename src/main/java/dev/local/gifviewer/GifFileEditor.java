// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Luigi Catello

package dev.local.gifviewer;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.beans.PropertyChangeListener;

final class GifFileEditor extends UserDataHolderBase implements FileEditor {
  private final VirtualFile file;
  private final GifViewerPanel panel;

  GifFileEditor(@NotNull VirtualFile file) {
    this.file = file;
    this.panel = new GifViewerPanel(file);
    Disposer.register(this, panel);
  }

  @Override public @NotNull JComponent getComponent() { return panel; }
  @Override public @Nullable JComponent getPreferredFocusedComponent() { return panel.getPreferredFocusedComponent(); }
  @Override public @NotNull String getName() { return "GIF"; }
  @Override public @NotNull VirtualFile getFile() { return file; }
  @Override public void setState(@NotNull FileEditorState state) { }
  @Override public boolean isModified() { return false; }
  @Override public boolean isValid() { return file.isValid(); }
  @Override public void selectNotify() { panel.onShown(); }
  @Override public void deselectNotify() { panel.onHidden(); }
  @Override public void addPropertyChangeListener(@NotNull PropertyChangeListener listener) { }
  @Override public void removePropertyChangeListener(@NotNull PropertyChangeListener listener) { }
  @Override public void dispose() { }
}
