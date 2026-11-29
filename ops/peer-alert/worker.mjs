const headers = { "Cache-Control": "no-store" };
const reply = (body, status = 200) => Response.json(body, { status, headers });

async function matchesToken(request, token) {
  if (!token) return false;
  const encoder = new TextEncoder();
  const digest = value => crypto.subtle.digest("SHA-256", encoder.encode(value));
  const [actual, expected] = await Promise.all([
    digest(request.headers.get("Authorization") ?? ""),
    digest("Bearer " + token),
  ]);
  return crypto.subtle.timingSafeEqual(actual, expected);
}

export default {
  async fetch(request, env) {
    if (new URL(request.url).pathname !== "/api/ops/secondary-heartbeat") return reply({}, 404);
    if (request.method !== "GET") return reply({}, 405);
    if (!await matchesToken(request, env.PHONE_ALERT_TOKEN)) return reply({}, 401);
    if (!env.COORDINATOR_KEY) return reply({ state: "unknown" }, 503);
    try {
      const response = await env.COORDINATOR.fetch("https://coordinator/status", {
        headers: { Authorization: "Bearer " + env.COORDINATOR_KEY },
        signal: AbortSignal.timeout(5000),
      });
      if (!response.ok) return reply({ state: "unknown" }, 503);
      const status = await response.json();
      const seen = status?.nodes?.secondary?.seen;
      if (typeof seen !== "number" || !Number.isFinite(seen) || seen <= 0 || seen > Date.now() + 5000) {
        return reply({ state: "unknown" }, 503);
      }
      return reply({ state: Date.now() - seen >= 45000 ? "down" : "up", heartbeat_seen_at_ms: seen });
    } catch {
      return reply({ state: "unknown" }, 503);
    }
  },
};
