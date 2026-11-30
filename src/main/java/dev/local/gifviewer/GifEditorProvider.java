// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Luigi Catello

package dev.local.gifviewer;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorPolicy;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

/** Opens every {@code .gif} file in {@link GifFileEditor} and hides the built-in static image viewer. */
public final class GifEditorProvider implements FileEditorProvider, DumbAware {
  private static final String EDITOR_TYPE_ID = "dev.local.gifviewer";

  @Override
  public boolean accept(@NotNull Project project, @NotNull VirtualFile file) {
    if (file.isDirectory()) return false;
    String extension = file.getExtension();
    return extension != null && extension.equalsIgnoreCase("gif");
  }

  @Override
  public boolean acceptRequiresReadAction() {
    return false;
  }

  @Override
  public @NotNull FileEditor createEditor(@NotNull Project project, @NotNull VirtualFile file) {
    UpdateSourceSetup.ensureConfigured();  // covers installs that did not restart the IDE (no appStarted event)
    return new GifFileEditor(file);
  }

  @Override
  public @NotNull String getEditorTypeId() {
    return EDITOR_TYPE_ID;
  }

  @Override
  public @NotNull FileEditorPolicy getPolicy() {
    return FileEditorPolicy.HIDE_OTHER_EDITORS;
  }
}
