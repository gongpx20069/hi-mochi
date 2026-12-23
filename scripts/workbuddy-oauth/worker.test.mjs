import assert from "node:assert/strict";
import { createHash, randomBytes } from "node:crypto";
import test from "node:test";
import worker from "./worker.mjs";

const env = {
  PUBLIC_ORIGIN: "https://oauth.example.org",
  CLIENT_ID: "test-client",
  CLIENT_SECRET: randomBytes(32).toString("base64"),
  TICKET_KEY: randomBytes(32).toString("base64"),
};
const verifier = randomBytes(32).toString("base64url");
const state = createHash("sha256").update(verifier, "ascii").digest("hex");
const code = "test+code&reserved=value";
const tokens = { access_token: "access", refresh_token: "rotated", expires_in: 3600 };

function get(path, cookie = "") {
  return worker.fetch(new Request(env.PUBLIC_ORIGIN + path, { headers: { Cookie: cookie } }), env);
}

function post(body) {
  return worker.fetch(new Request(`${env.PUBLIC_ORIGIN}/token`, {
    method: "POST", headers: { "Content-Type": "application/json; charset=utf-8" },
    body: JSON.stringify(body),
  }), env);
}

async function start() {
  const res = await get(`/start?state=${state}`);
  assert.equal(res.status, 302);
  const url = new URL(res.headers.get("Location"));
  assert.equal(url.origin + url.pathname, "https://www.workbuddy.cn/openapi/v2/authorize");
  assert.deepEqual(Object.fromEntries(url.searchParams), {
    state, response_type: "code", client_id: env.CLIENT_ID,
    redirect_uri: `${env.PUBLIC_ORIGIN}/callback`,
    scope: "user.localassistant.readable user.localassistant.invokable",
  });
  const cookie = res.headers.get("Set-Cookie");
  assert.match(cookie, /Secure; HttpOnly; SameSite=Lax/);
  return cookie.split(";")[0];
}

async function ticket() {
  const res = await get(`/callback?${new URLSearchParams({ state, code })}`, await start());
  assert.equal(res.status, 302);
  assert.equal(res.headers.get("Cache-Control"), "no-store");
  assert.match(res.headers.get("Set-Cookie"), /Max-Age=0/);
  const url = new URL(res.headers.get("Location"));
  assert.equal(`${url.protocol}//${url.host}${url.pathname}`, "mochi-workbuddy://oauth/callback");
  assert.deepEqual([...url.searchParams.keys()], ["state", "ticket"]);
  assert.equal(url.searchParams.get("state"), state);
  assert.match(url.searchParams.get("ticket"), /^[\w-]+$/);
  assert.ok(!(await res.text()).includes(code));
  return url.searchParams.get("ticket");
}

test("exchange passes only the confidential form to WorkBuddy and filters the result", async t => {
  const provider = t.mock.method(globalThis, "fetch", async () =>
    Response.json({ ...tokens, scope: "ignored", open_id: "ignored" }));
  const res = await post({ ticket: await ticket(), verifier });
  assert.equal(res.status, 200);
  assert.equal(res.headers.get("Cache-Control"), "no-store");
  assert.deepEqual(await res.json(), tokens);
  const [url, options] = provider.mock.calls[0].arguments;
  assert.equal(url, "https://www.workbuddy.cn/openapi/v2/token");
  assert.equal(options.method, "POST");
  assert.equal(options.redirect, "error");
  assert.equal(options.headers["Content-Type"], "application/x-www-form-urlencoded");
  assert.deepEqual(Object.fromEntries(options.body), {
    grant_type: "authorization_code", code, client_id: env.CLIENT_ID,
    client_secret: env.CLIENT_SECRET, redirect_uri: `${env.PUBLIC_ORIGIN}/callback`,
  });
});

test("refresh rotates or preserves the previous token when omitted", async t => {
  const provider = t.mock.method(globalThis, "fetch", async () => Response.json(tokens));
  const body = { refresh_token: "previous" };
  assert.deepEqual(await (await post(body)).json(), tokens);
  assert.deepEqual(Object.fromEntries(provider.mock.calls[0].arguments[1].body), {
    grant_type: "refresh_token", ...body, client_id: env.CLIENT_ID, client_secret: env.CLIENT_SECRET,
  });
  provider.mock.mockImplementation(async () => Response.json({ ...tokens, refresh_token: undefined }));
  assert.deepEqual(await (await post(body)).json(), { ...tokens, ...body });
});

test("browser state is mandatory, unique, unexpired and bound to its cookie", async t => {
  const now = Date.now();
  const cookie = await start();
  const path = `/callback?state=${state}&code=x`;
  assert.equal((await get(`/start?state=${"A".repeat(64)}`)).status, 400);
  assert.equal((await get(path)).status, 400);
  assert.equal((await get(path, cookie + "x")).status, 400);
  assert.equal((await get(path.replace(state, "0".repeat(64)), cookie)).status, 400);
  assert.equal((await get(`${path}&state=${state}`, cookie)).status, 400);
  assert.equal((await get(`${path}&error=denied`, cookie)).status, 400);
  t.mock.method(Date, "now", () => now + 610000);
  assert.equal((await get(path, cookie)).status, 400);
});

test("bad verifier, altered or expired ticket, and mixed grants never reach WorkBuddy", async t => {
  const provider = t.mock.method(globalThis, "fetch", async () => Response.json(tokens));
  const grant = { ticket: await ticket(), verifier };
  const now = Date.now();
  const modified = (grant.ticket.startsWith("A") ? "B" : "A") + grant.ticket.slice(1);
  assert.equal((await post({ ...grant, refresh_token: "previous" })).status, 400);
  assert.equal((await post({ refresh_token: "a".repeat(17000) })).status, 400);
  assert.equal((await post({ ...grant, ticket: modified })).status, 401);
  assert.equal((await post({ ...grant, verifier: verifier + "x" })).status, 401);
  t.mock.method(Date, "now", () => now + 120000);
  assert.equal((await post(grant)).status, 401);
  assert.equal(provider.mock.callCount(), 0);
});

test("invalid grants are distinguished from sanitized upstream failures", async t => {
  const provider = t.mock.method(globalThis, "fetch", async () =>
    Response.json({ error: "invalid_grant", error_description: env.CLIENT_SECRET }, { status: 400 }));
  const body = { refresh_token: "previous" };
  const denied = await post(body);
  assert.equal(denied.status, 401);
  assert.deepEqual(await denied.json(), { error: "invalid_grant" });
  for (const fail of [
    () => Response.json({ ...tokens, expires_in: -1 }),
    () => new Response(env.CLIENT_SECRET, { status: 503 }),
    () => { throw new Error(env.CLIENT_SECRET); },
  ]) {
    provider.mock.mockImplementation(fail);
    const res = await post(body);
    assert.equal(res.status, 502);
    assert.deepEqual(await res.json(), { error: "provider_error" });
  }
});
