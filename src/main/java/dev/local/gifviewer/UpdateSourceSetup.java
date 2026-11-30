// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Luigi Catello

package dev.local.gifviewer;

import com.intellij.ide.AppLifecycleListener;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.PluginDescriptor;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.updateSettings.impl.PluginUpdateSourceService;
import com.intellij.openapi.updateSettings.impl.UpdateSettings;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Makes the plugin's GitHub releases its update source, so a plugin installed from disk still receives updates
 * (otherwise the IDE reports "Unable to identify where Animated GIF Viewer was installed from").
 *
 * <ul>
 *   <li>Adds {@link #REPOSITORY_URL} to <i>Settings → Plugins → ⚙ → Manage Plugin Repositories</i>, once:
 *       if the user removes it later, it is not added back.</li>
 *   <li>Sets that repository as this plugin's <i>Updates from</i> source, only while the IDE has none recorded,
 *       so a source chosen by the user is never overridden.</li>
 * </ul>
 *
 * The update-source service is an IDE-internal API (2026.x); on IDEs without it this degrades to just adding the
 * repository, which older IDEs use for updates on their own.
 */
public final class UpdateSourceSetup implements AppLifecycleListener {
  public static final String REPOSITORY_URL =
    "https://github.com/louis1642/pycharm-gif-viewer-plugin/releases/latest/download/updatePlugins.xml";
  static final PluginId PLUGIN_ID = PluginId.getId("dev.local.gifviewer");
  private static final String REPOSITORY_ADDED_KEY = "dev.local.gifviewer.updateRepositoryAdded";
  private static final Logger LOG = Logger.getInstance(UpdateSourceSetup.class);
  private static final AtomicBoolean DONE = new AtomicBoolean();

  @Override
  public void appStarted() {
    ensureConfigured();
  }

  /** Idempotent and cheap after the first call; also called when an editor opens, to cover installs without a restart. */
  public static void ensureConfigured() {
    if (!DONE.compareAndSet(false, true)) return;
    try {
      addRepositoryOnce();
      assignUpdateSourceIfMissing();
    }
    catch (LinkageError | RuntimeException e) {
      LOG.warn("Could not configure the update source for " + PLUGIN_ID, e);
    }
  }

  private static void addRepositoryOnce() {
    PropertiesComponent properties = PropertiesComponent.getInstance();
    if (properties.getBoolean(REPOSITORY_ADDED_KEY, false)) return;
    List<String> hosts = UpdateSettings.getInstance().getStoredPluginHosts();
    if (!hosts.contains(REPOSITORY_URL)) {
      hosts.add(REPOSITORY_URL);
      LOG.info("Added plugin repository " + REPOSITORY_URL);
    }
    properties.setValue(REPOSITORY_ADDED_KEY, true);
  }

  private static void assignUpdateSourceIfMissing() {
    if (!PluginUpdateSourceService.isFunctionalitySupported()) return;
    // Only when our repository is still configured: never point updates at a repository the user removed.
    if (!UpdateSettings.getInstance().getStoredPluginHosts().contains(REPOSITORY_URL)) return;
    PluginDescriptor descriptor = PluginManagerCore.getPlugin(PLUGIN_ID);
    if (descriptor == null) return;
    PluginUpdateSourceService service = PluginUpdateSourceService.getInstance();
    if (!service.isMissingPluginUpdateSource(descriptor)) return;
    service.setPluginUpdateSourceId(PLUGIN_ID, service.createCustomRepositoryPluginUpdateSourceId(REPOSITORY_URL));
    LOG.info("Update source of " + PLUGIN_ID + " set to " + REPOSITORY_URL);
  }
}
