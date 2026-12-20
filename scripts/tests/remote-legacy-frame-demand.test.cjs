"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const repoRoot = path.resolve(__dirname, "..", "..");
const htmlPath = path.join(repoRoot, "app", "src", "main", "assets", "remote", "index.html");
const html = fs.readFileSync(htmlPath, "utf8");
const inlineScripts = [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)];
assert.ok(inlineScripts.length > 0, "legacy remote index.html must contain its inline script");
const legacyScript = inlineScripts[inlineScripts.length - 1][1];

function classList() {
  const values = new Set();
  return {
    add(...names) {
      names.forEach(name => values.add(name));
    },
    remove(...names) {
      names.forEach(name => values.delete(name));
    },
    toggle(name, force) {
      const next = force === undefined ? !values.has(name) : Boolean(force);
      if (next) values.add(name);
      else values.delete(name);
      return next;
    },
    contains(name) {
      return values.has(name);
    },
  };
}

function makeElement(id) {
  const attributes = new Map();
  const element = {
    id,
    textContent: "",
    className: "",
    hidden: false,
    disabled: false,
    value: "",
    checked: false,
    style: {},
    dataset: {},
    classList: classList(),
    addEventListener() {},
    removeEventListener() {},
    setAttribute(name, value) {
      attributes.set(name, String(value));
    },
    getAttribute(name) {
      return attributes.has(name) ? attributes.get(name) : null;
    },
    removeAttribute(name) {
      attributes.delete(name);
    },
    matches() {
      return false;
    },
    closest() {
      return null;
    },
    setPointerCapture() {},
    getBoundingClientRect() {
      return { width: 360, height: 160 };
    },
    getContext() {
      return {
        clearRect() {},
        beginPath() {},
        moveTo() {},
        lineTo() {},
        stroke() {},
        strokeStyle: "",
        lineWidth: 0,
      };
    },
  };
  Object.defineProperty(element, "src", {
    enumerable: true,
    get() {
      return element.getAttribute("src") || "";
    },
    set(value) {
      element.setAttribute("src", value);
    },
  });
  return element;
}

function baseState() {
  return {
    role: "view",
    control: { isController: false, held: false, epoch: 1 },
    host: { clients: 1, useHotspot: false, message: "" },
    power: { batteryPercent: 80, thermalStatus: 0, imageFps: 1 },
    camera: {
      name: "Test camera",
      state: "connected",
      exposureUs: 1_000_000,
      gain: 10,
      sensorTemperatureC: 20,
      fps: 1,
      previewPaused: false,
    },
    frames: { preferred: "main", main: 0, stack: 0, guide: 0 },
    guide: {
      calibrating: false,
      running: false,
      locked: false,
      raRmsPx: 0,
      decRmsPx: 0,
      totalRmsPx: 0,
      status: "",
      history: [],
    },
    sequence: {
      title: "M42",
      phase: "idle",
      framesDone: 0,
      plannedFrames: 0,
      revision: null,
      mode: "simple",
    },
    stack: { phase: "idle", accepted: 0, stars: 0, rmsPixels: 0 },
    mount: {
      state: "connected",
      focusPosition: 0,
      focusMoving: false,
      motion: "idle",
      motionLabel: "空闲",
    },
  };
}

function response(status, options = {}) {
  const headers = options.headers || {};
  return {
    status,
    ok: status >= 200 && status < 300,
    headers: {
      get(name) {
        const key = Object.keys(headers).find(candidate => candidate.toLowerCase() === name.toLowerCase());
        return key ? headers[key] : null;
      },
    },
    async json() {
      return options.json;
    },
    async blob() {
      return options.blob || { size: 64, type: "image/jpeg" };
    },
  };
}

async function flushPromises() {
  for (let index = 0; index < 24; index += 1) {
    await Promise.resolve();
  }
}

function createHarness({ state = baseState(), stateStatus = 200, frameResponder } = {}) {
  const ids = new Set([...legacyScript.matchAll(/\$\("([^"]+)"\)/g)].map(match => match[1]));
  const elements = new Map([...ids].map(id => [id, makeElement(id)]));
  const timers = new Map();
  const calls = [];
  const documentListeners = new Map();
  const windowListeners = new Map();
  let timerSequence = 1;
  let blobSequence = 1;
  let currentState = state;
  let currentStateStatus = stateStatus;
  let currentFrameResponder = frameResponder || (() => response(204));

  const document = {
    hidden: false,
    body: { classList: classList() },
    getElementById(id) {
      return elements.get(id) || null;
    },
    querySelectorAll() {
      return [];
    },
    addEventListener(type, listener) {
      if (!documentListeners.has(type)) documentListeners.set(type, []);
      documentListeners.get(type).push(listener);
    },
  };
  const window = {
    devicePixelRatio: 1,
    addEventListener(type, listener) {
      if (!windowListeners.has(type)) windowListeners.set(type, []);
      windowListeners.get(type).push(listener);
    },
  };

  function schedule(type, callback, delay) {
    const id = timerSequence++;
    timers.set(id, { id, type, callback, delay });
    return id;
  }

  const fetchStub = async (url, options = {}) => {
    calls.push({ url, options });
    if (url === "/api/v1/state") {
      if (currentStateStatus !== 200) return response(currentStateStatus);
      return response(200, { json: currentState });
    }
    if (url.startsWith("/api/v1/frame/")) {
      return currentFrameResponder(url, options);
    }
    throw new Error(`Unexpected fetch: ${url}`);
  };

  const context = {
    document,
    window,
    fetch: fetchStub,
    AbortController,
    URL: {
      createObjectURL(blob) {
        assert.ok(blob && blob.size > 0);
        return `blob:legacy-frame-${blobSequence++}`;
      },
      revokeObjectURL() {},
    },
    setTimeout(callback, delay) {
      return schedule("timeout", callback, delay);
    },
    clearTimeout(id) {
      timers.delete(id);
    },
    setInterval(callback, delay) {
      return schedule("interval", callback, delay);
    },
    clearInterval(id) {
      timers.delete(id);
    },
    Math,
    Number,
    String,
    Boolean,
    JSON,
    Date,
    Promise,
    Error,
    console,
  };
  vm.createContext(context);
  vm.runInContext(legacyScript, context, { filename: htmlPath });

  return {
    calls,
    elements,
    document,
    window,
    timers,
    getState: () => currentState,
    setState(next) {
      currentState = next;
    },
    setStateStatus(status) {
      currentStateStatus = status;
    },
    setFrameResponder(responder) {
      currentFrameResponder = responder;
    },
    frameCalls() {
      return calls.filter(call => call.url.startsWith("/api/v1/frame/"));
    },
    stateCalls() {
      return calls.filter(call => call.url === "/api/v1/state");
    },
    findTimer(predicate) {
      return [...timers.values()].find(predicate) || null;
    },
    findHeartbeatTimer() {
      return [...timers.values()].find(timer => timer.delay > 1000 && timer.delay <= 3000) || null;
    },
    async runTimer(timer) {
      assert.ok(timer, "expected timer to exist");
      timers.delete(timer.id);
      timer.callback();
      await flushPromises();
    },
    async dispatchDocument(type) {
      for (const listener of documentListeners.get(type) || []) listener();
      await flushPromises();
    },
    async dispatchWindow(type, event = {}) {
      for (const listener of windowListeners.get(type) || []) listener(event);
      await flushPromises();
    },
    async flush() {
      await flushPromises();
    },
  };
}

async function testInitialZeroSequenceFrameAndConditionalHeartbeat() {
  let frameCount = 0;
  const harness = createHarness({
    frameResponder(url, options) {
      assert.match(url, /^\/api\/v1\/frame\/(main|guide)\.jpg$/);
      assert.equal(options.method, "GET");
      assert.equal(options.credentials, "same-origin");
      frameCount += 1;
      if (frameCount === 1) return response(204);
      if (frameCount === 2) return response(200, { headers: { ETag: '"11"' } });
      assert.equal(options.headers["If-None-Match"], '"11"');
      return response(304, { headers: { ETag: '"11"' } });
    },
  });
  await harness.flush();

  const initialFrames = harness.frameCalls();
  assert.equal(initialFrames.length, 1, "seq=0 must still issue an explicit initial frame request");
  assert.equal(initialFrames[0].url, "/api/v1/frame/main.jpg");
  assert.equal(initialFrames[0].options.headers["If-None-Match"], undefined);
  assert.ok(
    harness.stateCalls().length >= 1,
    "the old page must still poll /api/v1/state"
  );
  assert.equal(
    harness.calls.some(call => call.url === "/api/v1/frame/guide.jpg"),
    false,
    "view-only sessions must not request guide frames"
  );

  const firstHeartbeat = harness.findHeartbeatTimer();
  assert.ok(firstHeartbeat, "an active preview must schedule the frame heartbeat");
  assert.ok(firstHeartbeat.delay < 5000, "frame heartbeat must stay below the Host 5s demand TTL");
  await harness.runTimer(firstHeartbeat);

  assert.equal(harness.frameCalls().length, 2);
  assert.equal(harness.frameCalls()[1].url, "/api/v1/frame/main.jpg");
  assert.equal(harness.elements.get("mainImage").getAttribute("src"), "blob:legacy-frame-1");
  assert.equal(harness.elements.get("mainImage").style.visibility, "visible");
  assert.equal(harness.elements.get("noImage").style.display, "none");

  const secondHeartbeat = harness.findHeartbeatTimer();
  assert.ok(secondHeartbeat, "304 responses must keep the demand heartbeat alive");
  await harness.runTimer(secondHeartbeat);

  const framesAfterNotModified = harness.frameCalls();
  assert.equal(framesAfterNotModified.length, 3);
  assert.equal(
    framesAfterNotModified[2].options.headers["If-None-Match"],
    '"11"',
    "heartbeat must send a conditional If-None-Match request"
  );
  assert.equal(harness.elements.get("mainImage").getAttribute("src"), "blob:legacy-frame-1");
  assert.ok(harness.findHeartbeatTimer(), "304 must not freeze future heartbeats");
}

async function testPauseHiddenAndAuthorizationStopDemand() {
  const harness = createHarness({
    frameResponder: () => response(204),
  });
  await harness.flush();
  assert.equal(harness.frameCalls().length, 1);

  harness.setState({ ...baseState(), camera: { ...baseState().camera, previewPaused: true } });
  let stateTimer = harness.findTimer(timer => timer.delay === 1000);
  assert.ok(stateTimer);
  await harness.runTimer(stateTimer);
  assert.equal(harness.findHeartbeatTimer(), null, "paused preview must stop frame demand");
  const framesWhilePaused = harness.frameCalls().length;

  harness.setState({ ...baseState(), camera: { ...baseState().camera, previewPaused: false } });
  stateTimer = harness.findTimer(timer => timer.delay === 1000);
  assert.ok(stateTimer);
  await harness.runTimer(stateTimer);
  assert.equal(harness.frameCalls().length, framesWhilePaused + 1, "resuming preview must request frames again");
  assert.ok(harness.findHeartbeatTimer());

  harness.document.hidden = true;
  await harness.dispatchDocument("visibilitychange");
  assert.equal(harness.timers.size, 0, "hidden page must stop state polling and frame heartbeats");
  const callsWhileHidden = harness.calls.length;
  await harness.flush();
  assert.equal(harness.calls.length, callsWhileHidden);

  harness.document.hidden = false;
  await harness.dispatchDocument("visibilitychange");
  assert.ok(harness.calls.length > callsWhileHidden, "visible page must resume polling and frame demand");

  harness.setStateStatus(401);
  stateTimer = harness.findTimer(timer => timer.delay === 1000);
  assert.ok(stateTimer);
  await harness.runTimer(stateTimer);
  assert.equal(harness.elements.get("auth").classList.contains("show"), true);
  assert.equal(harness.elements.get("mainImage").getAttribute("src"), null);
  assert.equal(harness.elements.get("mainImage").style.visibility, "hidden");
  assert.equal(harness.timers.size, 0, "unauthorized page must stop all requests and timers");
  const callsAfterUnauthorized = harness.calls.length;
  await harness.flush();
  assert.equal(harness.calls.length, callsAfterUnauthorized);
}

async function testReadOnlyGuideGateAndControllerSelection() {
  const initial = baseState();
  initial.frames.guide = 7;
  initial.guide.running = true;
  const harness = createHarness({
    state: initial,
    frameResponder(url) {
      return response(url === "/api/v1/frame/guide.jpg" ? 200 : 204);
    },
  });
  await harness.flush();
  assert(
    harness.frameCalls().some(call => call.url === "/api/v1/frame/main.jpg"),
    "read-only viewers must still receive the public main preview"
  );
  assert.equal(
    harness.frameCalls().some(call => call.url === "/api/v1/frame/guide.jpg"),
    false,
    "read-only viewers must not request the controller-only guide channel"
  );
  assert.equal(harness.document.body.classList.contains("read-only"), true);

  const active = baseState();
  active.role = "control";
  active.control.isController = true;
  active.frames.guide = 7;
  active.guide.running = true;
  harness.setState(active);
  const stateTimer = harness.findTimer(timer => timer.delay === 1000);
  assert.ok(stateTimer);
  await harness.runTimer(stateTimer);
  assert.equal(harness.document.body.classList.contains("read-only"), false);
  assert(
    harness.frameCalls().some(call => call.url === "/api/v1/frame/guide.jpg"),
    "the active controller must explicitly request guide frames too"
  );
}

async function testBfcachePageshowRestoresPollingAndFrameDemand() {
  const harness = createHarness({
    frameResponder: () => response(200, { headers: { ETag: '"21"' } }),
  });
  await harness.flush();
  assert.equal(harness.frameCalls().length, 1);
  assert.equal(harness.elements.get("mainImage").getAttribute("src"), "blob:legacy-frame-1");

  await harness.dispatchWindow("pagehide", { persisted: true });
  assert.equal(harness.elements.get("mainImage").getAttribute("src"), null);
  assert.equal(harness.elements.get("mainImage").style.visibility, "hidden");
  assert.equal(harness.timers.size, 0, "pagehide must keep stopping timers and requests");
  const callsAfterPageHide = harness.calls.length;

  await harness.dispatchWindow("pageshow", { persisted: false });
  assert.equal(harness.calls.length, callsAfterPageHide, "non-bfcache pageshow must not revive a disposed page");
  assert.equal(harness.timers.size, 0);

  harness.document.hidden = true;
  await harness.dispatchWindow("pageshow", { persisted: true });
  assert.equal(harness.calls.length, callsAfterPageHide, "hidden bfcache restore must wait for visibility");
  assert.equal(harness.timers.size, 0);
  harness.document.hidden = false;
  await harness.dispatchDocument("visibilitychange");
  await harness.flush();
  assert.ok(harness.stateCalls().length >= 2, "bfcache restore must resume state polling");
  assert.ok(harness.frameCalls().length >= 2, "bfcache restore must resume frame demand");
  assert.equal(harness.elements.get("mainImage").getAttribute("src"), "blob:legacy-frame-2");
  assert.equal(harness.elements.get("mainImage").style.visibility, "visible");
  assert.ok(harness.findHeartbeatTimer());

  await harness.dispatchWindow("pagehide", { persisted: true });
  const stateCallsBeforeVisiblePageshow = harness.stateCalls().length;
  const frameCallsBeforeVisiblePageshow = harness.frameCalls().length;
  assert.equal(harness.timers.size, 0);
  await harness.dispatchWindow("pageshow", { persisted: true });
  assert.ok(
    harness.stateCalls().length > stateCallsBeforeVisiblePageshow,
    "visible bfcache pageshow must resume polling immediately"
  );
  assert.ok(
    harness.frameCalls().length > frameCallsBeforeVisiblePageshow,
    "visible bfcache pageshow must restore frame demand"
  );
  assert.ok(harness.findHeartbeatTimer());
  assert.ok(harness.findTimer(timer => timer.delay === 1000), "state polling timer must resume");
}

(async () => {
  await testInitialZeroSequenceFrameAndConditionalHeartbeat();
  await testPauseHiddenAndAuthorizationStopDemand();
  await testReadOnlyGuideGateAndControllerSelection();
  await testBfcachePageshowRestoresPollingAndFrameDemand();
  process.stdout.write("PASS remote legacy frame demand\n");
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
