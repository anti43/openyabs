/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.plugin.api;

/**
 * A YaBS plugin. Implement it, list the class in
 * {@code META-INF/services/mpv5.plugin.api.YabsExtension} of your jar and drop
 * the jar into the plugins folder (or install it in Settings &gt; Plugins).
 * <p>
 * Everything a plugin adds through the {@link ExtensionContext} (commands,
 * settings pages, search results, listeners ...) is removed automatically
 * when it stops, so {@link #stop()} only needs to free what the plugin made
 * itself (threads, files, connections).
 * <pre>
 * public class Hello implements YabsExtension {
 *     public String id() { return "hello"; }
 *     public String name() { return "Hello"; }
 *     public void start(ExtensionContext ctx) {
 *         ctx.addCommand("Say hello", "Shows a greeting", () -&gt; ctx.notify("Hello!"));
 *     }
 * }
 * </pre>
 */
public interface YabsExtension {

    /**
     * @return a stable, unique id (e.g. "com.example.hello"); also names the
     * settings of the plugin
     */
    String id();

    /**
     * @return the name shown to the user
     */
    String name();

    /**
     * @return what the plugin does, one or two sentences
     */
    default String description() {
        return "";
    }

    /**
     * @return the version, e.g. "1.0"
     */
    default String version() {
        return "1.0";
    }

    /**
     * Returns the JAR manifest {@code Implementation-Version} when loaded from
     * a packaged plugin JAR, or {@code fallback} when running unjarred (e.g.
     * from compiled classes in tests). Bundled plugins use this so every YaBS
     * release that changes a plugin automatically bumps its version for
     * {@code PluginUpdateCheck}.
     *
     * @param type plugin class
     * @param fallback fallback version when not loaded from a JAR
     * @return resolved plugin version
     */
    static String jarVersionOr(Class<?> type, String fallback) {
        Package pkg = type == null ? null : type.getPackage();
        String impl = pkg == null ? null : pkg.getImplementationVersion();
        return (impl == null || impl.trim().isEmpty()) ? fallback : impl.trim();
    }

    /**
     * @return who made it
     */
    default String author() {
        return "";
    }

    /**
     * The license of the plugins made with YaBS: GNU GPL version 3
     */
    String GPL_3 = "GPL-3.0";

    /**
     * @return the license as SPDX identifier (e.g. {@value #GPL_3},
     * "MIT", "Apache-2.0") or a short text; shown in the plugin manager.
     * Empty: not stated
     */
    default String license() {
        return "";
    }

    /**
     * Screenshots shown in the plugin manager: https URLs (loaded only when
     * the user asks for them) or resources of the plugin jar (e.g.
     * "/org/example/hello/screenshot.png", found with
     * {@code getClass().getResource}). The https URLs are also listed in the
     * plugin catalog of a release, so the screenshots can be seen before the
     * plugin is installed.
     *
     * @return the screenshots, the first one is the main one; empty: none
     */
    default java.util.List<String> screenshots() {
        return java.util.Collections.emptyList();
    }

    /**
     * @return the minimum YaBS release version required by this extension (e.g. "2.0.9"),
     * or null if any version is supported
     */
    default String minYabsVersion() {
        return null;
    }

    /**
     * Whether this plugin should be enabled on first discovery when no explicit
     * user preference exists in {@code plugins.properties}. Optional built-in
     * system plugins override this to return {@code false}.
     *
     * @return {@code true} to enable by default, {@code false} to start disabled
     */
    default boolean enabledByDefault() {
        return true;
    }

    /**
     * Whether this plugin handles special-category personal data or
     * professional secrets (e.g. health data under GDPR Art. 9 / § 203 StGB)
     * that must not be exposed to external AI agents.
     *
     * @return {@code true} if external AI agent interfaces must be refused
     * while this plugin is installed and enabled
     */
    default boolean isGdprSensitive() {
        return false;
    }

    /**
     * Where YaBS looks for new versions of this plugin: a GitHub repository
     * as "owner/repository" (e.g. "example/yabs-hello"). Its latest release
     * (no pre-release) must be tagged with the version ("1.2.0" or "v1.2.0")
     * and have the plugin jar as an asset (the asset of the same file name as
     * the installed jar, otherwise the only .jar). YaBS compares the tag with
     * {@link #version()}, tells the user about a newer one and installs it on
     * request.
     * <p>
     * The plugins made with YaBS (folder plugins/ of the YaBS repository) need
     * nothing here: they are checked against the plugin list
     * (openyabs-plugins.json) of the latest YaBS release.
     *
     * @return "owner/repository" on GitHub, or null for no update check of
     * its own
     */
    default String updateSource() {
        return null;
    }

    /**
     * Starts the plugin: register commands, pages, listeners ... (called on
     * the Swing thread)
     *
     * @param ctx what YaBS offers to the plugin
     * @throws Exception the plugin is marked as failed with the message, YaBS
     * goes on
     */
    void start(ExtensionContext ctx) throws Exception;

    /**
     * Stops the plugin (called on the Swing thread). The contributions made
     * through the context are removed by YaBS.
     */
    default void stop() {
    }
}
