// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Luigi Catello

package dev.local.gifviewer.selftest;

import com.intellij.ide.plugins.RepositoryHelper;
import com.intellij.ide.plugins.newui.PluginUiModel;
import com.intellij.openapi.application.ApplicationInfo;
import com.intellij.openapi.application.ApplicationStarter;
import dev.local.gifviewer.UpdateSourceSetup;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Loads the published update repository with the IDE's own repository client (the same code path the update
 * checker uses, including GitHub's release redirects) and checks that it offers this plugin.
 *   gifviewer-check-repo [expected-version] [repository-url]
 */
public final class CheckRepositoryStarter implements ApplicationStarter {
  @Override
  public void main(@NotNull List<String> args) {
    String expected = args.size() > 1 ? args.get(1) : null;
    String url = args.size() > 2 ? args.get(2) : UpdateSourceSetup.REPOSITORY_URL;
    Thread worker = new Thread(() -> {
      int code = 1;
      try {
        List<PluginUiModel> plugins =
          RepositoryHelper.loadPluginModels(url, ApplicationInfo.getInstance().getBuild(), null);
        System.out.println("repository: " + url);
        for (PluginUiModel node : plugins) {
          System.out.println("offers: " + node.getPluginId() + " " + node.getVersion() + " <- " + node.getDownloadUrl());
          boolean ours = node.getPluginId().getIdString().equals("dev.local.gifviewer");
          if (ours && (expected == null || expected.equals(node.getVersion()))) code = 0;
        }
      }
      catch (Throwable t) {
        System.out.println("ERROR loading repository: " + t);
      }
      System.out.println(code == 0 ? "REPOSITORY CHECK PASSED" : "REPOSITORY CHECK FAILED");
      System.out.flush();
      Runtime.getRuntime().halt(code);
    }, "gifviewer-check-repo");
    worker.setDaemon(true);
    worker.start();
  }

  @Override
  public boolean isHeadless() {
    return true;
  }
}
