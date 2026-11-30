const fs = require("node:fs/promises");
const path = require("node:path");
const { withAndroidManifest, withDangerousMod, withMainApplication } = require("expo/config-plugins");

const bootAction = "android.intent.action.BOOT_COMPLETED";

module.exports = function withPeerAlerts(config) {
  const nativePackage = config.android?.package;
  if (!nativePackage) throw new Error("Android package is required for peer alerts.");
  config = withAndroidManifest(config, mod => {
    const manifest = mod.modResults.manifest;
    const app = manifest.application[0];
    manifest["uses-permission"] ??= [];
    for (const permission of ["FOREGROUND_SERVICE", "FOREGROUND_SERVICE_SPECIAL_USE",
      "RECEIVE_BOOT_COMPLETED", "POST_NOTIFICATIONS", "VIBRATE", "SYSTEM_ALERT_WINDOW", "USE_FULL_SCREEN_INTENT"]) {
      const name = "android.permission." + permission;
      if (!manifest["uses-permission"].some(item => item.$["android:name"] === name)) {
        manifest["uses-permission"].push({ $: { "android:name": name } });
      }
    }
    app.service ??= [];
    const service = nativePackage + ".PeerAlertService";
    if (!app.service.some(item => item.$["android:name"] === service)) {
      app.service.push({
        $: { "android:name": service, "android:exported": "false", "android:foregroundServiceType": "specialUse" },
        property: [{ $: { "android:name": "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE",
          "android:value": "User-enabled monitoring of secondary league server outages" } }],
      });
    }
    app.activity ??= [];
    const alertActivity = nativePackage + ".PeerAlertActivity";
    if (!app.activity.some(item => item.$["android:name"] === alertActivity)) {
      app.activity.push({
        $: {
          "android:name": alertActivity,
          "android:exported": "false",
          "android:excludeFromRecents": "true",
          "android:noHistory": "true",
          "android:showWhenLocked": "true",
          "android:turnScreenOn": "true",
          "android:screenOrientation": "portrait"
        }
      });
    }
    app.receiver ??= [];
    const receiver = nativePackage + ".PeerAlertBootReceiver";
    let bootReceiver = app.receiver.find(item => item.$["android:name"] === receiver);
    if (!bootReceiver) {
      bootReceiver = { $: { "android:name": receiver, "android:exported": "false" } };
      app.receiver.push(bootReceiver);
    }
    bootReceiver["intent-filter"] = [{ action: [{ $: { "android:name": bootAction } },
      { $: { "android:name": "android.intent.action.MY_PACKAGE_REPLACED" } }] }];
    return mod;
  });
  config = withMainApplication(config, mod => {
    const anchor = "PackageList(this).packages.apply {";
    const registration = "add(PeerAlertPackage())";
    if (!mod.modResults.contents.includes(registration)) {
      if (!mod.modResults.contents.includes(anchor)) throw new Error("Cannot register the peer alert Android package.");
      mod.modResults.contents = mod.modResults.contents.replace(anchor, anchor + "\n              " + registration);
    }
    return mod;
  });
  return withDangerousMod(config, ["android", async mod => {
    const target = path.join(mod.modRequest.platformProjectRoot, "app/src/main/java", ...nativePackage.split("."));
    await fs.mkdir(target, { recursive: true });
    for (const file of ["PeerAlertService.kt", "PeerAlertBootReceiver.kt", "PeerAlertPackage.kt", "PeerAlertOverlay.kt", "PeerAlertActivity.kt"]) {
      const source = await fs.readFile(path.join(__dirname, "peer-alert", file), "utf8");
      await fs.writeFile(path.join(target, file), source.replace(/^package com\.usautodarts\.league\b/, "package " + nativePackage));
    }
    return mod;
  }]);
};
