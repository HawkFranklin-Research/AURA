"use strict";
const el = id => document.getElementById(id);
let key, model, controller, needsReset = false;

async function request(path, options = {}, token = key) {
  const result = await fetch(path, {
    ...options,
    headers: {"Authorization": "Bearer " + token, "Content-Type": "application/json"},
    cache: "no-store"
  });
  if (!result.ok) {
    const data = await result.json();
    throw new Error(data.error?.message || "Phone unavailable");
  }
  return result;
}

const SESSION_KEY = "aura_local_browser_key";

async function finishConnect() {
  model = (await (await request("/v1/models")).json()).data[0].id;
  el("model").textContent = "● Connected · " + model;
  el("welcome").hidden = true;
  el("chat").hidden = el("reset").hidden = false;
  el("notice").textContent = "";
  el("prompt").focus();
}

async function loginWithCode(code) {
  if (!key) {
    key = (await (await request("/login", {method:"POST"}, code)).json()).key;
    try { sessionStorage.setItem(SESSION_KEY, key); } catch {}
  }
  await finishConnect();
}

el("login").onsubmit = async event => {
  event.preventDefault();
  try {
    const code = el("code").value.trim();
    el("code").value = "";
    await loginWithCode(code);
  } catch (error) { el("notice").textContent = error.message; }
};

// Auto-connect from URL fragment (#code=...) or recover across tab refreshes
(async () => {
  const hash = window.location.hash || "";
  const match = hash.match(/code=([^&]+)/);
  if (match) {
    history.replaceState(null, "", window.location.pathname);
    try {
      await loginWithCode(decodeURIComponent(match[1]));
      return;
    } catch (error) {
      el("notice").textContent = error.message;
    }
  }
  try {
    const cached = sessionStorage.getItem(SESSION_KEY);
    if (cached) {
      key = cached;
      await finishConnect();
    }
  } catch {
    key = null;
    try { sessionStorage.removeItem(SESSION_KEY); } catch {}
  }
})();

function bubble(user, text) {
  const article = document.createElement("article");
  if (user) article.className = "user";
  const label = document.createElement("strong");
  label.textContent = user ? "You" : "AURA";
  const body = document.createElement("div");
  body.textContent = text;
  article.append(label, body);
  el("messages").append(article);
  return body;
}

async function stream(result, body) {
  const reader = result.body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer = "", ended = false;
  try {
    while (true) {
      const {value, done} = await reader.read();
      if (done) throw new Error("Connection interrupted");
      buffer += value;
      let split;
      while ((split = buffer.indexOf("\n\n")) !== -1) {
        const frame = buffer.slice(0, split);
        buffer = buffer.slice(split + 2);
        if (!frame.startsWith("data:")) continue;
        const payload = frame.slice(5).trim();
        if (payload === "[DONE]" && ended) return;
        const data = JSON.parse(payload);
        if (data.error) throw new Error(data.error.message);
        const choice = data.choices[0];
        if (choice.finish_reason) ended = true;
        if (choice.finish_reason === "length") {
          needsReset = true;
          el("notice").textContent = "The context limit may have cut this reply short. Start a new chat.";
        }
        if (choice.delta.content) {
          const nearBottom = document.body.scrollHeight - window.innerHeight - window.scrollY < 180;
          body.append(choice.delta.content);
          if (nearBottom) window.scrollTo(0, document.body.scrollHeight);
        }
      }
    }
  } finally { reader.releaseLock(); }
}

el("compose").onsubmit = async event => {
  event.preventDefault();
  const input = el("prompt").value.trim();
  if (!input || controller || needsReset) return;
  controller = new AbortController();
  el("prompt").value = el("notice").textContent = "";
  el("empty").hidden = el("send").hidden = el("reset").disabled = true;
  el("stop").hidden = false;
  bubble(true, input);
  const body = bubble(false, "");
  window.scrollTo(0, document.body.scrollHeight);
  try {
    const result = await request("/aura/chat", {method:"POST", signal:controller.signal,
      body:JSON.stringify({model, input})});
    await stream(result, body);
  } catch (error) {
    const stopped = controller.signal.aborted;
    controller.abort();
    needsReset = true;
    el("notice").textContent = (stopped ? "Stopped" : error.message) + ". Choose New chat to continue.";
  } finally {
    controller = null;
    el("stop").hidden = true;
    el("send").hidden = el("reset").disabled = false;
    el("send").disabled = needsReset;
  }
};
el("prompt").onkeydown = event => {
  if (event.key === "Enter" && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    el("compose").requestSubmit();
  }
};
el("stop").onclick = () => controller?.abort();
el("reset").onclick = async () => {
  el("reset").disabled = el("send").disabled = true;
  needsReset = true;
  try {
    await request("/aura/chat", {method:"DELETE"});
    needsReset = false;
    el("messages").replaceChildren();
    el("notice").textContent = "";
    el("empty").hidden = false;
    el("prompt").focus();
  } catch (error) { el("notice").textContent = error.message + ". Try again shortly."; }
  finally { el("reset").disabled = false; el("send").disabled = needsReset; }
};
window.addEventListener("pagehide", () => {
  if (key) request("/aura/chat", {method:"DELETE", keepalive:true}).catch(() => {});
});
