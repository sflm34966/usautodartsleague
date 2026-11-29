module.exports = ({ config }) => {
  if (process.env.USADL_BUILD_VARIANT !== "manager") return config;
  return {
    ...config,
    version: "0.7.33",
    runtimeVersion: "0.7.33-manager",
    android: { ...config.android, versionCode: 103 },
    plugins: [...(config.plugins ?? []), "./plugins/withPeerAlerts"],
  };
};
