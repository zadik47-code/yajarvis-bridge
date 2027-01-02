-- Вечерние итоги: КБЖУ, дела и недавние Business-сообщения.
local TZ_OFFSET = {
  ["UTC"]=0, ["Etc/UTC"]=0, ["Europe/London"]=0, ["Europe/Moscow"]=180,
  ["Europe/Berlin"]=60, ["Europe/Paris"]=60, ["Europe/Kyiv"]=120,
  ["Europe/Istanbul"]=180, ["Asia/Yekaterinburg"]=300,
  ["Asia/Almaty"]=300, ["Asia/Novosibirsk"]=420,
  ["Asia/Krasnoyarsk"]=480, ["Asia/Irkutsk"]=480, ["Asia/Vladivostok"]=600,
}

local function trim(s) return (tostring(s or ""):gsub("^%s+", ""):gsub("%s+$", "")) end
local function now_ms()
  if type(jarvis) == "table" and type(jarvis.now) == "function" then
    local ok, v = pcall(jarvis.now)
    if ok and type(v) == "number" then return v end
  end
  return nil
end
local function tz_offset()
  local tz = ""
  if type(jarvis) == "table" and type(jarvis.info) == "table" then tz = trim(tostring(jarvis.info.timezone or "")) end
  if TZ_OFFSET[tz] ~= nil then return TZ_OFFSET[tz] end
  local sign, h = tz:match("^UTC([+-])(%d+)")
  if sign and h then return (sign == "+" and 1 or -1) * tonumber(h) * 60 end
  return 0
end
local function local_minutes()
  local ms = now_ms(); if not ms then return nil end
  local total = math.floor(ms / 1000) + tz_offset() * 60
  return math.floor((((total % 86400) + 86400) % 86400) / 60)
end
local function local_day()
  local ms = now_ms(); if not ms then return nil end
  local total = math.floor(ms / 1000) + tz_offset() * 60
  return math.floor(total / 86400)
end
local function parse_time(v)
  local h, m = tostring(v or ""):match("^(%d%d?):(%d%d)$")
  h, m = tonumber(h), tonumber(m)
  if not h or not m or h > 23 or m > 59 then return nil end
  return h * 60 + m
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
local function plugin_text(id, tool, args)
  if type(jarvis) ~= "table" or type(jarvis.plugins) ~= "table" or type(jarvis.plugins.call) ~= "function" then
    return nil
  end
  local ok, res = pcall(jarvis.plugins.call, id, tool, args or {}, { timeout_ms = 8000 })
  if not ok or type(res) ~= "table" or not res.ok then return nil end
  local result = res.result
  if type(result) == "table" then
    local text = result.text or result.message or result.summary or ""
    return text ~= "" and tostring(text) or nil
  end
  if type(result) == "string" and result ~= "" then return result end
  return nil
end
local function simplify_business(text)
  if not text then return nil end
  if text:lower():find("нет", 1, true) then return nil end
  return text
end
local function build_summary()
  local parts = {}
  local kbju = plugin_text("kbju-state", "kbju_summary", {})
  if kbju and kbju ~= "" then parts[#parts + 1] = "🍎 " .. kbju end
  local todo = plugin_text("todo", "todo", { action = "list" })
  if todo and todo ~= "" then parts[#parts + 1] = "✅ " .. todo end
  local biz = simplify_business(plugin_text("tg-sender", "business_recent", { hours = 24 }))
  if biz then parts[#parts + 1] = "💬 " .. biz end
  if #parts == 0 then return "За сегодня данных для итогов нет." end
  return "Итоги дня:\n\n" .. table.concat(parts, "\n\n")
end
local function send_telegram(text)
  if jarvis.settings and jarvis.settings.send_telegram == false then return end
  if type(jarvis) == "table" and type(jarvis.plugins) == "table" and type(jarvis.plugins.call) == "function" then
    pcall(jarvis.plugins.call, "tg-sender", "send", { text = text }, { timeout_ms = 10000 })
  end
end
local function emit(text, speak)
  if speak and type(jarvis) == "table" and type(jarvis.say) == "function" then pcall(jarvis.say, text) end
  send_telegram(text)
end
local function maybe_schedule()
  local today = local_day()
  if not today then return end
  local now = local_minutes()
  local target = parse_time(jarvis.settings and jarvis.settings.summary_time or "21:00")
  if not now or not target or now ~= target then return end
  if tonumber(store_get("last_day") or -1) == today then return end
  store_set("last_day", today)
  local text = build_summary()
  emit(text, true)
end
local function handle(text)
  text = trim(tostring(text or "")):lower():gsub("ё", "е")
  if text == "итоги дня" or text == "вечерний отчет" or text == "подведи итоги"
      or text == "итоги за день" or text == "что сегодня" then
    local summary = build_summary()
    send_telegram(summary)
    return summary
  end
  return nil
end
return {
  init = function()
    jarvis.status("Итоги дня: " .. tostring((jarvis.settings and jarvis.settings.summary_time) or "21:00"))
    if type(jarvis) == "table" and type(jarvis.timers) == "table" and type(jarvis.timers.every) == "function" then
      pcall(jarvis.timers.every, 60000, function()
        local ok, err = pcall(maybe_schedule)
        if not ok then jarvis.status("Ошибка итогов: " .. tostring(err)) end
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
