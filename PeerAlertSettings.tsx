import React, { useCallback, useEffect, useState } from "react";
import { AppState, Button, Linking, NativeModules, PermissionsAndroid, Platform, Text, TextInput, View } from "react-native";

type PeerAlerts = {
  version: string;
  versionCode: number;
  isEnabled(): Promise<boolean>;
  isPaused(): Promise<boolean>;
  enable(code: string): Promise<boolean>;
  disable(): Promise<boolean>;
  setPaused(paused: boolean): Promise<boolean>;
  canDrawOverlays(): Promise<boolean>;
  canPostNotifications(): Promise<boolean>;
  canUseFullScreenIntent(): Promise<boolean>;
  sendTestNotification(): Promise<boolean>;
  requestOverlayAccess(): Promise<boolean>;
  requestFullScreenIntentAccess(): Promise<boolean>;
};

export const peerAlerts: PeerAlerts | undefined =
  Platform.OS === "android" ? NativeModules.USADLPeerAlerts : undefined;

export default function PeerAlertSettings() {
  const [enabled, setEnabled] = useState<boolean>();
  const [paused, setPaused] = useState(false);
  const [overlayAllowed, setOverlayAllowed] = useState(false);
  const [notificationsAllowed, setNotificationsAllowed] = useState(false);
  const [fullScreenAllowed, setFullScreenAllowed] = useState(false);
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");

  const refresh = useCallback(async () => {
    if (!peerAlerts) return;
    try {
      const [isEnabled, isPaused, canOverlay, canNotify, canFullScreen] = await Promise.all([
        peerAlerts.isEnabled(), peerAlerts.isPaused(), peerAlerts.canDrawOverlays(),
        peerAlerts.canPostNotifications(), peerAlerts.canUseFullScreenIntent(),
      ]);
      setEnabled(isEnabled);
      setPaused(isPaused);
      setOverlayAllowed(canOverlay);
      setNotificationsAllowed(canNotify);
      setFullScreenAllowed(canFullScreen);
    } catch {
      setMessage("Could not read the server alert settings.");
    }
  }, []);

  useEffect(() => {
    void refresh();
    const listener = AppState.addEventListener("change", state => {
      if (state === "active") void refresh();
    });
    return () => listener.remove();
  }, [refresh]);

  async function enableMonitoring() {
    if (!peerAlerts) return;
    setBusy(true);
    setMessage("");
    try {
      if (Number(Platform.Version) >= 33) {
        const result = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS);
        if (result !== PermissionsAndroid.RESULTS.GRANTED) {
          setMessage("Allow Dart League notifications in Android settings to turn on monitoring.");
          return;
        }
      }
      setEnabled(await peerAlerts.enable(code.trim()));
      setPaused(false);
      setCode("");
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Could not enable server monitoring.");
    } finally {
      setBusy(false);
      void refresh();
    }
  }

  async function togglePause() {
    if (!peerAlerts) return;
    setBusy(true);
    setMessage("");
    try {
      setPaused(await peerAlerts.setPaused(!paused));
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Could not change the alert setting.");
    } finally {
      setBusy(false);
      void refresh();
    }
  }

  async function sendTestNotification() {
    if (!peerAlerts) return;
    setBusy(true);
    setMessage("");
    try {
      await peerAlerts.sendTestNotification();
      setMessage("Test alert sent. Check your phone notifications.");
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Could not send the test alert.");
    } finally {
      setBusy(false);
      void refresh();
    }
  }

  async function openPermission(kind: "overlay" | "fullScreen") {
    if (!peerAlerts) return;
    setBusy(true);
    setMessage(kind === "overlay"
      ? "In Android settings, allow US AutoDarts League Manager to display over other apps, then return here."
      : "In Android settings, allow full-screen notifications if Android offers that option, then return here.");
    try {
      if (kind === "overlay") await peerAlerts.requestOverlayAccess();
      else await peerAlerts.requestFullScreenIntentAccess();
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Could not open that Android setting.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <View style={{ padding: 14, gap: 10, backgroundColor: "#102334", borderRadius: 8, marginBottom: 10 }}>
      <Text style={{ color: "#fff", fontWeight: "bold" }}>Server Alerts</Text>
      <Text style={{ color: "#c4d1de" }}>
        {enabled
          ? paused
            ? "Monitoring continues in the background. Phone alerts are paused; resume them here without entering the alert code again."
            : "Monitoring continues in the background. A secondary outage gets one full-screen alert, followed by a notification update every minute with time since the last heartbeat."
          : "Get a full-screen alert when the secondary goes down, then a notification update every minute until it returns or you pause alerts."}
      </Text>
      {enabled === false && (
        <TextInput accessibilityLabel="Server alert code" placeholder="Server alert code"
          placeholderTextColor="#a7b5c4" value={code} onChangeText={setCode} secureTextEntry
          autoCapitalize="none" autoCorrect={false} autoComplete="off"
          style={{ color: "#fff", padding: 10, borderWidth: 1, borderColor: "#8295aa", borderRadius: 5 }} />
      )}
      {enabled === false ? (
        <Button title={busy ? "Starting…" : "Turn on monitoring"} onPress={enableMonitoring}
          disabled={busy || !code.trim()} />
      ) : enabled ? (
        <Button title={busy ? "Updating…" : paused ? "Resume phone alerts" : "Pause phone alerts"}
          onPress={togglePause} disabled={busy} />
      ) : null}

      {enabled && <Text style={{ color: overlayAllowed ? "#91e6aa" : "#ffd2a3" }}>
        {overlayAllowed
          ? "Full-screen alert over other apps: allowed."
          : "Allow display over other apps so the first alert can take over the screen while the phone is unlocked."}
      </Text>}
      {enabled && <Button title={overlayAllowed ? "Over-other-apps access is on" : "Allow full-screen alert over other apps"}
        onPress={() => openPermission("overlay")} disabled={busy || overlayAllowed} />}

      {enabled && <Text style={{ color: notificationsAllowed ? "#91e6aa" : "#ff9c8a" }}>
        {notificationsAllowed
          ? "Phone alert notifications are allowed."
          : "Android is blocking the Server alerts notification category. Turn it on in Android notification settings."}
      </Text>}
      {enabled && <Button title={busy ? "Sending…" : "Send test notification"}
        onPress={sendTestNotification} disabled={busy} />}

      {enabled && <Text style={{ color: fullScreenAllowed ? "#91e6aa" : "#ffd2a3" }}>
        {fullScreenAllowed
          ? "Lock-screen full-screen notification access is available."
          : "For a locked phone, Android may require full-screen notification access. The overlay permission covers an unlocked phone."}
      </Text>}
      {enabled && !fullScreenAllowed && <Button title="Check lock-screen alert access"
        onPress={() => openPermission("fullScreen")} disabled={busy} />}

      {!!message && <Text accessibilityLiveRegion="polite" style={{ color: "#ffd2a3" }}>{message}</Text>}
      <Button title="Android notification settings" onPress={() => { void Linking.openSettings(); }} />
    </View>
  );
}
