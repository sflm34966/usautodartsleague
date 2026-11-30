module.exports = ({ config }) => {
  if (process.env.USADL_BUILD_VARIANT !== "manager") return config;
  return {
    ...config,
    name: "US AutoDarts League Manager",
    version: "0.7.36",
    runtimeVersion: "0.7.36-manager",
    android: { ...config.android, package: "com.usautodarts.league.manager", versionCode: 106 },
    plugins: [...(config.plugins ?? []), "./plugins/withPeerAlerts"],
  };
};
