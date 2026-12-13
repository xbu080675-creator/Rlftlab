#!/usr/bin/env python3
"""Materialize a pinned Kiko host for the RiftLab Agent migration; never alters main."""
import argparse
import base64
import pathlib
import shutil
import subprocess

ROOT = pathlib.Path(__file__).resolve().parents[1]
KIKO_URL = "https://github.com/ccch1mneyyy/dsh-go.git"
KIKO_REV = "7d5a2252054e7cf033f87785322162e750b8ec74"

def replace(path, old, new):
    text = path.read_text(encoding="utf-8")
    if text.count(old) != 1:
        raise RuntimeError(f"Expected exactly one migration anchor in {path}: {old}")
    path.write_text(text.replace(old, new), encoding="utf-8")

def run(*args, cwd=None):
    subprocess.run(args, cwd=cwd, check=True)

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("destination", type=pathlib.Path, help="New empty directory outside the RiftLab source tree")
    args = parser.parse_args()
    dest = args.destination.resolve()
    if dest.exists() or dest == ROOT or ROOT in dest.parents:
        parser.error("Choose a new, nonexistent directory outside RiftLab")
    run("git", "init", str(dest))
    run("git", "remote", "add", "origin", KIKO_URL, cwd=dest)
    run("git", "fetch", "--depth=1", "origin", KIKO_REV, cwd=dest)
    run("git", "checkout", "--detach", "FETCH_HEAD", cwd=dest)
    actual = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=dest, text=True).strip()
    if actual != KIKO_REV:
        raise RuntimeError("Unexpected host revision")
    android = dest / "app/android"
    module = android / "riftlab_engine"
    shutil.copytree(ROOT / "app/src/main", module / "src/main")
    # Use the original source dependencies, preserving the native data plane and assets.
    original = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
    dependencies = original[original.index("dependencies {"):].split("\n// dev.94:")[0].strip()
    gradle = '''plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.riftlab.app"
    compileSdk = 36
    defaultConfig {
        minSdk = 28
        buildConfigField("String", "VERSION_NAME", "\\"agent-migration\\"")
        buildConfigField("int", "VERSION_CODE", "94")
        buildConfigField("String", "APPLICATION_ID", "\\"com.riftlab.app.agent\\"")
        buildConfigField("String", "GITHUB_ACCELERATOR_BASE_URLS", "\\"\\"")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
'''
    (module / "build.gradle.kts").write_text(gradle + "\n" + dependencies + "\n", encoding="utf-8")
    icon = module / "src/main/icon/riftlab_launcher.webp.b64"
    if icon.exists():
        target = module / "src/main/res/drawable-nodpi/ic_launcher_riftlab.webp"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(base64.b64decode(icon.read_text()))
    # Explicitly retain only required permissions and native components; the Flutter host owns
    # launcher, app identity, signing, theme, and updates. Do not merge the old launcher.
    manifest = module / "src/main/AndroidManifest.xml"
    manifest.write_text('''<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.INTERNET"/>
    <uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW"/>
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE"/>
    <application>
        <uses-native-library android:name="libvndksupport.so" android:required="false"/>
        <uses-native-library android:name="libOpenCL.so" android:required="false"/>
        <activity android:name="com.riftlab.app.MainActivity" android:exported="false" android:theme="@style/Theme.RiftLab"/>
        <activity android:name="com.riftlab.app.ui.EntityDetailActivity" android:exported="false" android:theme="@style/Theme.RiftLab"/>
        <service android:name="com.riftlab.app.overlay.RiftOverlayService" android:exported="false" android:foregroundServiceType="specialUse">
            <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="User-started esports match overlay"/>
        </service>
    </application>
</manifest>
''', encoding="utf-8")
    settings = android / "settings.gradle.kts"
    replace(settings, '    id("com.android.application") version "9.1.0" apply false',
            '    id("com.android.application") version "9.1.0" apply false\n    id("com.android.library") version "9.1.0" apply false\n    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0" apply false')
    replace(settings, 'include(":app")', 'include(":app")\ninclude(":riftlab_engine")')
    host_gradle = android / "app/build.gradle.kts"
    replace(host_gradle, 'applicationId = "io.github.ccch1mneyyy.dsh_app"', 'applicationId = "com.riftlab.app.agent"')
    replace(host_gradle, '        minSdk = 26', '        minSdk = 28')
    replace(host_gradle, 'else -> "DSH Go"', 'else -> "RiftLab Agent"')
    replace(host_gradle, 'dependencies {', 'dependencies {\n    implementation(project(":riftlab_engine"))')
    # Keep the namespace and actual Android class names unchanged, but retarget shortcuts
    # and prevent the inherited updater from ever offering another application's APK.
    shortcut = android / "app/src/main/res/xml/shortcuts.xml"
    shortcut.write_text(shortcut.read_text(encoding="utf-8").replace(
        'android:targetPackage="io.github.ccch1mneyyy.dsh_app"',
        'android:targetPackage="com.riftlab.app.agent"'), encoding="utf-8")
    host_gradle.write_text(host_gradle.read_text(encoding="utf-8").replace(
        'android:targetPackage=\\"io.github.ccch1mneyyy.dsh_app',
        'android:targetPackage=\\"com.riftlab.app.agent'), encoding="utf-8")
    updater = dest / "app/lib/update/update_config.dart"
    text = updater.read_text(encoding="utf-8")
    first = text.index("UpdateSources defaultUpdateSources() =>")
    last = text.index(";", first) + 1
    text = text[:first] + "UpdateSources defaultUpdateSources() => const UpdateSources(useGithubApi: false, mirrors: []);" + text[last:]
    text = text.replace("const updateRepo = 'ccch1mneyyy/dsh-go';", "const updateRepo = 'xbu080675-creator/Rlftlab';")
    updater.write_text(text, encoding="utf-8")
    # Keep the common visual/runtime base but hide consumer-specific modules.
    slim = dest / "app/lib/state/slim_mode_state.dart"
    replace(slim, "bool get on => hidden.isNotEmpty;", "bool get on => true;")
    replace(slim, "bool shows(SlimFeature feature) => !hidden.contains(feature);",
            "bool shows(SlimFeature feature) => false;")
    replace(slim, "return const SlimModeState();",
            "return SlimModeState(hidden: SlimFeature.values.toSet());")
    replace(slim, "state = SlimModeState(hidden: hidden, loaded: true);",
            "state = SlimModeState(hidden: {...hidden, ...SlimFeature.values}, loaded: true);")
    replace(slim, "Future<void> set(Set<SlimFeature> hidden) async {",
            "Future<void> set(Set<SlimFeature> hidden) async {\n    hidden = {...hidden, ...SlimFeature.values};")
    host_manifest = android / "app/src/main/AndroidManifest.xml"
    replace(host_manifest, '<data android:scheme="dshgo" />', '<data android:scheme="riftlab" />')
    # Restore the native esports workspace through an explicit user-operated host entry.
    activity = android / "app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/MainActivity.kt"
    replace(activity, '                "getTimeZoneId" -> result.success(TimeZone.getDefault().id)',
            '''                "openRiftLabEsports" -> {
                    startActivity(Intent(this, com.riftlab.app.MainActivity::class.java))
                    result.success(null)
                }
                "getTimeZoneId" -> result.success(TimeZone.getDefault().id)''')
    app_dart = dest / "app/lib/app.dart"
    replace(app_dart, "import 'package:flutter/material.dart';",
            "import 'package:flutter/material.dart';\\nimport 'package:flutter/services.dart';")
    replace(app_dart, "home: widget.home ?? const RootGate(),",
            "home: widget.home ?? const _RiftLabWorkspace(),")
    with app_dart.open("a", encoding="utf-8") as out:
        out.write('''

class _RiftLabWorkspace extends StatelessWidget {
  const _RiftLabWorkspace();

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        Material(
          color: Theme.of(context).colorScheme.surface,
          child: SafeArea(
            bottom: false,
            child: Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                const Icon(Icons.sports_esports_outlined),
                const SizedBox(width: 8),
                TextButton.icon(
                  icon: const Icon(Icons.calendar_month_outlined),
                  label: const Text('赛事工作台'),
                  onPressed: () async {
                    try {
                      await const MethodChannel('dsh/app')
                          .invokeMethod<void>('openRiftLabEsports');
                    } on PlatformException catch (_) {
                      if (context.mounted) {
                        ScaffoldMessenger.of(context).showSnackBar(
                          const SnackBar(content: Text('无法打开赛事工作台')),
                        );
                      }
                    }
                  },
                ),
              ],
            ),
          ),
        ),
        const Expanded(child: RootGate()),
      ],
    );
  }
}
''')
    # Register read-only tools with the existing authenticated phone MCP transport, without
    # accessibility or the foreground/UI execution path.
    phone = android / "app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/PhoneControl.kt"
    replace(phone, 'McpServer(PhoneToolCatalog.listJson(),', 'McpServer(com.riftlab.app.agent.RiftEsportsTools.catalog,')
    replace(phone, 'if (call.name == DiagnosticsTool.NAME) PhoneCallWork({ call.run() })',
            '''if (com.riftlab.app.agent.RiftEsportsTools.handles(call.name)) PhoneCallWork({
            call.run { name, args, _ ->
                try {
                    ToolOutput(com.riftlab.app.agent.RiftEsportsTools.call(app, name, args))
                } catch (e: Exception) {
                    ToolOutput("RiftLab esports data unavailable: " + e.javaClass.simpleName, isError = true)
                }
            }
        })
        else if (call.name == DiagnosticsTool.NAME) PhoneCallWork({ call.run() })''')
    # Filtering the catalog is not sufficient: reject direct calls to unlisted
    # generic phone tools too, while preserving the authenticated transport.
    replace(phone, 'private fun unavailableTool(name: String): ToolOutput? {',
            '''private fun unavailableTool(name: String): ToolOutput? {
        if (!com.riftlab.app.agent.RiftEsportsTools.handles(name)) {
            return ToolOutput("RiftLab provides esports data tools only.", isError = true)
        }''')
    # Start the data engine as soon as the authenticated Harness phone bridge starts,
    # not only when the first model tool call arrives. Keep the startup off the UI thread.
    replace(phone, 'PhoneGuest.writeFiles(rootfs, app.assets.open("phone/skills.mjs").bufferedReader().use { it.readText() })',
            '''Thread({
                runCatching { com.riftlab.app.RiftLabApplication.initializeEngine(app) }
            }, "riftlab-data-warmup").apply { isDaemon = true; start() }
            PhoneGuest.writeFiles(rootfs, app.assets.open("phone/skills.mjs").bufferedReader().use { it.readText() })''')
    print(f"Prepared pinned Flutter host at {dest}. This is a migration workspace, not a verified APK.")

if __name__ == "__main__":
    main()
