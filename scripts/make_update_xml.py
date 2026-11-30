# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
"""Write the custom plugin repository descriptor (updatePlugins.xml) for one release.

JetBrains IDEs poll this file (Settings > Plugins > Manage Plugin Repositories) to find plugin updates.
Each release publishes it next to the jar, so the stable URL
    https://github.com/<owner>/<repo>/releases/latest/download/updatePlugins.xml
always describes the newest release.

Usage: python3 scripts/make_update_xml.py <plugin.xml> <jar-download-url>   (writes to stdout)
"""

import sys
import xml.etree.ElementTree as ET


def main() -> int:
    descriptor_path, jar_url = sys.argv[1], sys.argv[2]
    descriptor = ET.parse(descriptor_path).getroot()

    def text(tag: str) -> str:
        node = descriptor.find(tag)
        return (node.text or "").strip() if node is not None else ""

    plugin_id, version = text("id"), text("version")
    idea_version = descriptor.find("idea-version")
    if not plugin_id or not version or idea_version is None:
        print("plugin.xml needs <id>, <version> and <idea-version>", file=sys.stderr)
        return 1

    plugins = ET.Element("plugins")
    plugin = ET.SubElement(plugins, "plugin", id=plugin_id, url=jar_url, version=version)
    ET.SubElement(plugin, "idea-version",
                  {k: v for k, v in idea_version.attrib.items() if k in ("since-build", "until-build")})
    for tag in ("name", "vendor", "description", "change-notes"):
        if text(tag):
            ET.SubElement(plugin, tag).text = text(tag)  # HTML is escaped; equivalent to the CDATA in plugin.xml

    ET.indent(plugins)
    sys.stdout.write('<?xml version="1.0" encoding="UTF-8"?>\n')
    sys.stdout.write(ET.tostring(plugins, encoding="unicode") + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
