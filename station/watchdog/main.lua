-- Сторож: проверяет сеть, Telegram-опрос и ключевые плагины.
local function trim(s) return (tostring(s or ""):gsub("^%s+", ""):gsub("%s+$", "")) end
local function now_ms()
  if type(jarvis) == "table" and type(jarvis.now) == "function" then
    local ok, v = pcall(jarvis.now); if ok and type(v) == "number" then return v end
  end
  return nil
end
local function setting(key, default)
  if type(jarvis) == "table" and type(jarvis.settings) == "table" and jarvis.settings[key] ~= nil then return jarvis.settings[key] end
  return default
end
local function store_get(k)
  if type(jarvis) == "table" and type(jarvis.store) == "table" and type(jarvis.store.get) == "function" then
    local ok, v = pcall(jarvis.store.get, k); if ok then return v end
  end
  return nil
end
local function store_set(k, v)
  if type(jarvis) == "table" and type(jarvis.store) == "table" and type(jarvis.store.set) == "function" then
    local ok = pcall(jarvis.store.set, k, v); return ok == true
  end
  return false
end
local function send_telegram(text)
  if setting("send_telegram", true) == false then return false end
  if type(jarvis) ~= "table" or type(jarvis.plugins) ~= "table" or type(jarvis.plugins.call) ~= "function" then return false end
  local ok, res = pcall(jarvis.plugins.call, "tg-sender", "send", { text = text }, { timeout_ms = 5000 })
  return ok and type(res) == "table" and res.ok == true
end
local function notify_local(text)
  if setting("local_notify", true) == false then return end
  if type(jarvis) == "table" and type(jarvis.notify) == "function" then
    pcall(jarvis.notify, text, { id = "watchdog", ttl_days = 1 })
  end
end
local function health_call()
  if type(jarvis) ~= "table" or type(jarvis.plugins) ~= "table" or type(jarvis.plugins.call) ~= "function" then return nil end
  local ok, res = pcall(jarvis.plugins.call, "tg-sender", "health", {}, { timeout_ms = 5000 })
  if not ok or type(res) ~= "table" or res.ok ~= true then return nil end
  return type(res.result) == "table" and res.result or nil
end
local function current_problems()
  local problems = {}
  if type(jarvis) == "table" and type(jarvis.online) == "function" then
    local ok, online = pcall(jarvis.online)
    if ok and online == false then problems[#problems + 1] = "нет сети/времени" end
  end
  local health = health_call()
  local telegram_bad = false
  if health then
    if health.listen_enabled ~= false then
      if health.ok == false or (tonumber(health.fail_streak) or 0) > 0 then
        telegram_bad = true
        problems[#problems + 1] = "Telegram не отвечает"
      else
        local last = tonumber(health.last_poll_ok_ms)
        local now = now_ms()
        if last and now and now - last > 600000 then
          telegram_bad = true
          problems[#problems + 1] = "Telegram давно не отвечал"
        end
      end
    end
  else
    problems[#problems + 1] = "нет ответа от tg-sender"
    telegram_bad = true
  end
  if type(jarvis) == "table" and type(jarvis.plugins) == "table" and type(jarvis.plugins.list) == "function" then
    local ok, list = pcall(jarvis.plugins.list)
    if ok and type(list) == "table" then
      local present = {}
      for _, p in ipairs(list) do if type(p) == "table" and p.id then present[p.id] = true end end
      local required = setting("required_plugins", "tg-sender,find-phone")
      for id in tostring(required):gmatch("[^,%s]+") do
        if present[id] ~= true then problems[#problems + 1] = "не запущен плагин " .. id end
      end
    end
  end
  return problems, telegram_bad
end
local function check(make_alert)
  local problems, telegram_bad = current_problems()
  local key = table.concat(problems, "; ")
  local last = tostring(store_get("watchdog_state") or "")
  if #problems == 0 then
    if last ~= "" and make_alert then
      local msg = "✅ Сторож: связь и плагины в порядке."
      if telegram_bad or last:find("Telegram", 1, true) then
        -- Telegram уже доступен, пробуем написать туда.
        if not send_telegram(msg) then notify_local(msg) end
      else
        send_telegram(msg)
      end
    end
    if key ~= last then store_set("watchdog_state", "") end
    return "Сторож: всё в порядке."
  end
  if make_alert and key ~= last then
    local msg = "⚠️ Сторож: " .. key
    if telegram_bad then notify_local(msg)
    else
      if not send_telegram(msg) then notify_local(msg) end
    end
    store_set("watchdog_state", key)
  elseif key ~= last then
    store_set("watchdog_state", key)
  end
  return "Сторож: " .. key
end
local function handle(text)
  local t = trim(text):lower()
  if t == "статус сторожа" or t == "watchdog" or t == "watchdog статус" or t == "проверь связь" then
    return (check(false))
  end
  return nil
end
return {
  init = function()
    local interval = math.max(30, math.min(1800, tonumber(setting("check_interval_s", 120)) or 120))
    jarvis.status("Сторож: проверка каждые " .. interval .. " с")
    if type(jarvis.timers) == "table" and type(jarvis.timers.every) == "function" then
      pcall(jarvis.timers.every, interval * 1000, function()
        local ok, err = pcall(check, true)
        if not ok then jarvis.status("Сторож: " .. tostring(err)) end
      end)
    end
  end,
  command = handle,
  voice_command = function(req)
    local answer = handle(req.text)
    if answer == nil then return { status = "declined" } end
    return { status = "handled", answer = answer }
  end,
}
