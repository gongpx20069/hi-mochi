// Register PUBLIC_ORIGIN/callback at https://open.workbuddy.cn/docs/openapi.
// Set PUBLIC_ORIGIN (HTTPS origin without trailing slash), CLIENT_ID,
// CLIENT_SECRET and TICKET_KEY (32 random bytes, standard base64) using
// `npx wrangler secret put NAME`. Never enable request logging or tracing.
// Test locally with Node 22+: node --test worker.test.mjs

const provider = "https://www.workbuddy.cn/openapi/v2";
const scope = "user.localassistant.readable user.localassistant.invokable";
const cookie = "__Host-workbuddy";
const cookieAttributes = "Path=/; Secure; HttpOnly; SameSite=Lax";
const headers = {
  "Cache-Control": "no-store",
  "Referrer-Policy": "no-referrer",
  "Content-Security-Policy": "default-src 'none'; frame-ancestors 'none'; base-uri 'none'",
  "X-Content-Type-Options": "nosniff",
};
const utf8 = new TextEncoder();
const text = value => typeof value === "string" && value.trim().length > 0;
const error = (status, error) => Response.json({ error }, { status, headers });
const invalidGrant = () => error(401, "invalid_grant");
const badRequest = () => error(400, "invalid_request");

function decode(value) {
  return Uint8Array.from(atob(value), c => c.charCodeAt(0));
}

// Distinct authenticated contexts keep a browser cookie from being used as a ticket.
function context(env, purpose, iv) {
  const additionalData = utf8.encode(JSON.stringify([env.PUBLIC_ORIGIN, env.CLIENT_ID, purpose]));
  return { name: "AES-GCM", iv, additionalData };
}

async function seal(env, key, purpose, payload, seconds) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const data = utf8.encode(JSON.stringify({ ...payload, expires: Date.now() + seconds * 1000 }));
  const encrypted = await crypto.subtle.encrypt(context(env, purpose, iv), key, data);
  return btoa(String.fromCharCode(...iv, ...new Uint8Array(encrypted)))
    .replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
}

async function open(env, key, purpose, value) {
  if (!text(value) || !/^[\w-]{1,8192}$/.test(value)) return null;
  try {
    const bytes = decode(value.replaceAll("-", "+").replaceAll("_", "/"));
    const data = await crypto.subtle.decrypt(
      context(env, purpose, bytes.slice(0, 12)), key, bytes.slice(12),
    );
    const payload = JSON.parse(new TextDecoder().decode(data));
    return payload.expires > Date.now() ? payload : null;
  } catch {
    return null;
  }
}

async function authorize(request, url, env, key) {
  const params = url.searchParams;
  const state = params.get("state");
  if (params.getAll("state").length !== 1 || !/^[a-f0-9]{64}$/.test(state)) return badRequest();
  if (url.pathname === "/start") {
    const query = new URLSearchParams({
      response_type: "code", client_id: env.CLIENT_ID,
      redirect_uri: `${env.PUBLIC_ORIGIN}/callback`, scope, state,
    });
    const binding = await seal(env, key, "browser", { state }, 600);
    return new Response(null, {
      status: 302,
      headers: {
        ...headers, Location: `${provider}/authorize?${query}`,
        "Set-Cookie": `${cookie}=${binding}; Max-Age=600; ${cookieAttributes}`,
      },
    });
  }

  const binding = request.headers.get("Cookie")?.split(/;\s*/)
    .find(entry => entry.startsWith(`${cookie}=`))?.slice(cookie.length + 1);
  const session = await open(env, key, "browser", binding);
  if (session?.state !== state) return badRequest();
  const code = params.get("code");
  if (params.has("error") || params.getAll("code").length !== 1 || !text(code) || code.length > 1024) {
    return badRequest();
  }
  const ticket = await seal(env, key, "ticket", { code, state }, 120);
  const location = `mochi-workbuddy://oauth/callback?state=${state}&ticket=${ticket}`;
  return new Response(`<a href="${location.replace("&", "&amp;")}">Open Mochi</a>`, {
    status: 302,
    headers: {
      ...headers, Location: location, "Content-Type": "text/html; charset=utf-8",
      "Set-Cookie": `${cookie}=; Max-Age=0; ${cookieAttributes}`,
    },
  });
}

async function readBody(request) {
  if (request.headers.get("Content-Type")?.split(";")[0].trim().toLowerCase() !== "application/json") {
    return null;
  }
  const reader = request.body?.getReader();
  if (!reader) return null;
  const bytes = new Uint8Array(16384);
  let offset = 0;
  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    if (value.length > bytes.length - offset) {
      await reader.cancel();
      return null;
    }
    bytes.set(value, offset);
    offset += value.length;
  }
  return JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(bytes.subarray(0, offset)));
}

async function token(request, env, key) {
  const body = await readBody(request).catch(() => null);
  if (!body || typeof body !== "object") return badRequest();
  const fields = Object.keys(body).length;
  let grant;
  if (fields === 1 && text(body.refresh_token)) {
    grant = { grant_type: "refresh_token", refresh_token: body.refresh_token };
  } else if (fields === 2 && text(body.ticket) && text(body.verifier)) {
    if (!/^[A-Za-z0-9._~-]{43,128}$/.test(body.verifier)) return invalidGrant();
    const payload = await open(env, key, "ticket", body.ticket);
    if (!payload) return invalidGrant();
    const hash = await crypto.subtle.digest("SHA-256", utf8.encode(body.verifier));
    const state = Array.from(new Uint8Array(hash), b => b.toString(16).padStart(2, "0")).join("");
    if (state !== payload.state) return invalidGrant();
    grant = {
      grant_type: "authorization_code", code: payload.code,
      redirect_uri: `${env.PUBLIC_ORIGIN}/callback`,
    };
  } else {
    return badRequest();
  }

  try {
    const response = await fetch(`${provider}/token`, {
      method: "POST", redirect: "error", signal: AbortSignal.timeout(15000),
      headers: { Accept: "application/json", "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ ...grant, client_id: env.CLIENT_ID, client_secret: env.CLIENT_SECRET }),
    });
    const result = await response.json();
    if (result?.error === "invalid_grant") return invalidGrant();
    const { access_token, refresh_token = grant.refresh_token, expires_in } = result;
    if (!response.ok || result.error || !text(access_token) || !text(refresh_token) ||
        !Number.isSafeInteger(expires_in) || expires_in <= 0) {
      return error(502, "provider_error");
    }
    return Response.json({ access_token, refresh_token, expires_in }, { headers });
  } catch {
    return error(502, "provider_error");
  }
}

export default {
  async fetch(request, env) {
    try {
      const url = new URL(request.url);
      if (url.protocol !== "https:" || url.origin !== env.PUBLIC_ORIGIN) return badRequest();
      if (![env.CLIENT_ID, env.CLIENT_SECRET, env.TICKET_KEY].every(text)) return error(500, "configuration_error");
      const raw = decode(env.TICKET_KEY);
      if (raw.length !== 32) return error(500, "configuration_error");
      const key = await crypto.subtle.importKey("raw", raw, "AES-GCM", false, ["encrypt", "decrypt"]);
      if (request.method === "GET" && ["/start", "/callback"].includes(url.pathname)) {
        return await authorize(request, url, env, key);
      }
      if (request.method === "POST" && url.pathname === "/token" && !url.search) {
        return await token(request, env, key);
      }
      return error(404, "not_found");
    } catch {
      return error(500, "server_error");
    }
  },
};
