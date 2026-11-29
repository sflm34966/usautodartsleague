import React, { useEffect, useState } from "react";
import { Button, Linking, NativeModules, PermissionsAndroid, Platform, Text, TextInput, View } from "react-native";

type PeerAlerts = {
  version: string;
  versionCode: number;
  isEnabled(): Promise<boolean>;
  enable(code: string): Promise<boolean>;
  disable(): Promise<boolean>;
};

export const peerAlerts: PeerAlerts | undefined =
  Platform.OS === "android" ? NativeModules.USADLPeerAlerts : undefined;

export default function PeerAlertSettings() {
  const [enabled, setEnabled] = useState<boolean>();
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");

  useEffect(() => {
    peerAlerts?.isEnabled().then(setEnabled).catch(() => {
      setMessage("Could not read the server alert setting.");
    });
  }, []);

  async function changeAlerts() {
    if (!peerAlerts || enabled === undefined) return;
    setBusy(true);
    setMessage("");
    try {
      if (enabled) {
        setEnabled(await peerAlerts.disable());
        return;
      }
      if (Number(Platform.Version) >= 33) {
        const result = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS);
        if (result !== PermissionsAndroid.RESULTS.GRANTED) {
          setMessage("Allow Dart League notifications in Android settings to enable alerts.");
          return;
        }
      }
      setEnabled(await peerAlerts.enable(code.trim()));
      setCode("");
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Could not change server alerts.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <View style={{ padding: 14, gap: 10, backgroundColor: "#102334", borderRadius: 8, marginBottom: 10 }}>
      <Text style={{ color: "#fff", fontWeight: "bold" }}>Server Alerts</Text>
      <Text style={{ color: "#c4d1de" }}>
        {enabled ? "Watching for secondary outages and recovery." : "Receive a phone alert when the secondary goes down or comes back."}
      </Text>
      {enabled === false && (
        <TextInput accessibilityLabel="Server alert code" placeholder="Server alert code"
          placeholderTextColor="#a7b5c4" value={code} onChangeText={setCode} secureTextEntry
          autoCapitalize="none" autoCorrect={false} autoComplete="off"
          style={{ color: "#fff", padding: 10, borderWidth: 1, borderColor: "#8295aa", borderRadius: 5 }} />
      )}
      <Button title={enabled ? "Turn off alerts" : "Turn on alerts"} onPress={changeAlerts}
        disabled={busy || enabled === undefined || (!enabled && !code.trim())} />
      {!!message && <Text accessibilityLiveRegion="polite" style={{ color: "#ffd2a3" }}>{message}</Text>}
      <Button title="Android notification settings" onPress={() => { void Linking.openSettings(); }} />
    </View>
  );
}
