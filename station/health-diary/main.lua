-- Отдельный дневник веса. Записи приходят из Health Connect или голосом.
local function trim(s) return (tostring(s or ""):gsub("^%s+", ""):gsub("%s+$", "")) end
local function now_ms()
  if type(jarvis) == "table" and type(jarvis.now) == "function" then
    local ok, v = pcall(jarvis.now); if ok and type(v) == "number" then return v end
  end
  return nil
end
local TZ = { ["UTC"]=0, ["Europe/Moscow"]=180, ["Europe/Berlin"]=60, ["Europe/Kyiv"]=120, ["Europe/Istanbul"]=180 }
local function tz_offset()
  local tz = ""
  if type(jarvis) == "table" and type(jarvis.info) == "table" then tz = trim(tostring(jarvis.info.timezone or "")) end
  if TZ[tz] ~= nil then return TZ[tz] end
  local sign, h = tz:match("^UTC([+-])(%d+)")
  if sign and h then return (sign == "+" and 1 or -1) * tonumber(h) * 60 end
  return 0
end
local function civil_from_days(z)
  z = z + 719468
  local era = math.floor(z / 146097)
  local doe = z - era * 146097
  local yoe = math.floor((doe - math.floor(doe / 1460) + math.floor(doe / 36524) - math.floor(doe / 146096)) / 365)
  local y = yoe + era * 400
  local doy = doe - (365 * yoe + math.floor(yoe / 4) - math.floor(yoe / 100))
  local mp = math.floor((5 * doy + 2) / 153)
  local d = doy - math.floor((153 * mp + 2) / 5) + 1
  local m = mp + (mp < 10 and 3 or -9)
  if m <= 2 then y = y + 1 end
  return y, m, d
end
local function today_string()
  local ms = now_ms(); if not ms then return nil end
  local day = math.floor((math.floor(ms / 1000) + tz_offset() * 60) / 86400)
  local y, m, d = civil_from_days(day)
  return string.format("%04d-%02d-%02d", y, m, d)
end
local function pretty_date(s)
  local y, m, d = tostring(s or ""):match("^(%d%d%d%d)%-(%d%d)%-(%d%d)$")
  if y then return string.format("%s.%s.%s", d, m, y) end
  return tostring(s or "")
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
local function load_entries()
  local v = store_get("weight_entries")
  if type(v) ~= "table" then return {} end
  return v
end
local function save_entries(entries)
  while #entries > 365 do table.remove(entries, 1) end
  store_set("weight_entries", entries)
end
local function parse_weight(s)
  s = trim(tostring(s or "")):gsub(",", "."):gsub("[^%d%.]", "")
  local n = tonumber(s)
  if not n or n <= 0 or n > 500 then return nil end
  return n
end
local function add_entry(weight, date)
  if not weight or weight <= 0 then return nil end
  date = date or today_string() or "unknown"
  local entries = load_entries()
  if #entries > 0 and tostring(entries[#entries].date) == tostring(date) then
    entries[#entries].weight = weight
  else
    entries[#entries + 1] = { date = date, weight = weight }
  end
  save_entries(entries)
  return weight, date
end
local function last_entry()
  local entries = load_entries()
  return entries[#entries]
end
local function history_text(limit)
  local entries = load_entries()
  if #entries == 0 then return "Дневник веса пуст." end
  limit = math.max(1, math.min(30, tonumber(limit) or 7))
  local start = math.max(1, #entries - limit + 1)
  local lines = {}
  for i = #entries, start, -1 do
    lines[#lines + 1] = pretty_date(entries[i].date) .. " — " .. tostring(entries[i].weight) .. " кг"
  end
  return "Дневник веса:\n" .. table.concat(lines, "\n")
end
local function handle(text)
  text = trim(tostring(text or "")):lower():gsub("ё", "е")
  local weight, rest = text:match("^вес[%s:%-—]+([%d%.,]+)(.*)$")
  if weight then
    local w = parse_weight(weight)
    local date = rest:match("дата[%s:%-—]+(%d%d%d%d%-%d%d%-%d%d)")
    if not w then return "Не понял вес. Скажи, например: вес 81.2." end
    add_entry(w, date)
    return "Записал вес: " .. tostring(w) .. " кг (" .. pretty_date(date or today_string() or "") .. ")."
  end
  local manual = text:match("^запиши вес[%s:%-—]+([%d%.,]+)")
  if manual then
    local w = parse_weight(manual)
    if not w then return "Не понял вес." end
    add_entry(w, today_string())
    return "Записал вес: " .. tostring(w) .. " кг."
  end
  if text:find("какой у меня вес", 1, true) or text:find("последний вес", 1, true)
      or text:find("текущий вес", 1, true) or text == "вес" then
    local e = last_entry()
    if not e then return "Дневник веса пуст." end
    return "Последний вес: " .. tostring(e.weight) .. " кг (" .. pretty_date(e.date) .. ")."
  end
  if text:find("вес за неделю", 1, true) then return history_text(7) end
  if text:find("дневник веса", 1, true) or text:find("история веса", 1, true) then return history_text(10) end
  return nil
end
return {
  init = function() jarvis.status("Дневник веса готов") end,
  command = handle,
  voice_command = function(req)
    local answer = handle(req.text)
    if answer == nil then return { status = "declined" } end
    return { status = "handled", answer = answer }
  end,
  tools = {
    { name = "weight_add", description = "Записать вес в дневник.", parameters = { type="object", properties={ weight={type="number"}, date={type="string"} }, required={"weight"} }, handler=function(args) local w=parse_weight(args.weight); if not w then return "Неверный вес." end; add_entry(w, args.date); return "Записал вес." end },
    { name = "weight_last", description = "Последний вес из дневника.", parameters = { type="object", properties={} }, handler=function() local e=last_entry(); return e and (tostring(e.weight).." кг ("..pretty_date(e.date)..")") or "Дневник пуст." end },
    { name = "weight_history", description = "История веса.", parameters = { type="object", properties={} }, handler=function() return history_text(10) end },
  },
}
