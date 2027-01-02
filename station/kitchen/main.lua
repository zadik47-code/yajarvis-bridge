-- Кухня: остатки, список покупок и подсказки по КБЖУ.
local function trim(s) return (tostring(s or ""):gsub("^%s+", ""):gsub("%s+$", "")) end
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
local function load_list(key)
  local v = store_get(key)
  if type(v) ~= "table" then return {} end
  return v
end
local function save_list(key, list)
  while #list > 100 do table.remove(list, 1) end
  store_set(key, list)
end
local function item_clean(s)
  s = trim(s):gsub("^[%-—:%s]+", ""):gsub("[%.,;]+$", "")
  return s
end
local function split_items(s)
  local out = {}
  for part in tostring(s or ""):gmatch("[^,]+") do
    local item = item_clean(part:gsub("^%s*и%s+", ""))
    if item ~= "" then out[#out + 1] = item end
  end
  return out
end
local function has_item(list, item)
  local needle = item:lower()
  for _, x in ipairs(list) do if tostring(x):lower() == needle then return true end end
  return false
end
local function add_items(list, items)
  local added = {}
  for _, item in ipairs(items) do
    if not has_item(list, item) then list[#list + 1] = item; added[#added + 1] = item end
  end
  return added
end
local function remove_items(list, items)
  local removed = {}
  for _, item in ipairs(items) do
    local needle = item:lower()
    for i = #list, 1, -1 do
      if tostring(list[i]):lower() == needle then table.remove(list, i); removed[#removed + 1] = item end
    end
  end
  return removed
end
local function list_text(list)
  if #list == 0 then return "пусто" end
  return table.concat(list, ", ")
end
local function plugin_text(id, tool, args)
  if type(jarvis) ~= "table" or type(jarvis.plugins) ~= "table" or type(jarvis.plugins.call) ~= "function" then return nil end
  local ok, res = pcall(jarvis.plugins.call, id, tool, args or {}, { timeout_ms = 8000 })
  if not ok or type(res) ~= "table" or not res.ok then return nil end
  local result = res.result
  if type(result) == "table" then
    local text = result.text or result.message or ""
    return text ~= "" and tostring(text) or nil
  end
  return type(result) == "string" and result or nil
end
local function lower_contains(text, needle)
  return tostring(text or ""):lower():find(tostring(needle or ""):lower(), 1, true) ~= nil
end
local function ask_jarvis(prompt)
  if type(jarvis) ~= "table" or type(jarvis.ask) ~= "function" then return nil, "AI недоступен" end
  local ok, res = pcall(jarvis.ask, prompt, { speak = false })
  if not ok or type(res) ~= "table" or res.ok ~= true then
    return nil, type(res) == "table" and tostring(res.error or "AI не ответил") or "AI не ответил"
  end
  local answer = trim(tostring(res.answer or res.text or ""))
  if answer == "" then return nil, "AI вернул пусто" end
  return answer
end
local function want_from_kitchen(args)
  local items = split_items(args and args.items or "")
  if #items == 0 then return "Что добавить? Назови продукты." end
  local fridge = load_list("kitchen_fridge")
  local added = add_items(fridge, items)
  save_list("kitchen_fridge", fridge)
  if #added == 0 then return "Это уже есть в холодильнике." end
  return "Добавил в холодильник: " .. table.concat(added, ", ") .. "."
end
local function suggest()
  local fridge = load_list("kitchen_fridge")
  local shopping = load_list("kitchen_shopping")
  local kbju = plugin_text("kbju-state", "kbju_summary", {}) or "КБЖУ недоступно"
  local mem = plugin_text("memory", "memory_recall", { query = "еда питание аллергия предпочтения цель вес", limit = 8, tag = "profile" })
  local prompt = "Ты кулинарный помощник. Учитывай остаток КБЖУ и продукты из холодильника. "
      .. "Предложи 2–3 простых блюда, которые можно приготовить. Для каждого — коротко состав и примерные ккал/БЖУ. "
      .. "Если продуктов не хватает, укажи, что купить. Не выдумывай, что продукты есть.\n\n"
      .. "КБЖУ: " .. kbju .. "\nВ холодильнике: " .. list_text(fridge)
      .. "\nСписок покупок: " .. list_text(shopping)
  if mem and not lower_contains(mem, "нет") then prompt = prompt .. "\nВажные предпочтения и ограничения: " .. mem end
  local answer, err = ask_jarvis(prompt)
  if not answer then return "Не удалось подобрать блюда: " .. tostring(err) end
  return answer
end
local function handle(args, text)
  if text:find("что приготовить", 1, true) or text == "что поесть" or text == "что мне поесть" then return suggest() end
  if text:find("что в холодильнике", 1, true) or text == "холодильник" then
    return "В холодильнике: " .. list_text(load_list("kitchen_fridge")) .. "."
  end
  if text:find("список покупок", 1, true) or text:find("что купить", 1, true) or text:find("что докупить", 1, true) then
    return "Купить: " .. list_text(load_list("kitchen_shopping")) .. "."
  end
  local add_fridge = text:match("^добавь в холодильник%(?%s*(.+)$") or text:match("^положи в холодильник%s*(.+)$")
  if add_fridge then return want_from_kitchen({ items = add_fridge }) end
  local add_shop = text:match("^добавь в список покупок%s*(.+)$") or text:match("^в список покупок%s*(.+)$")
  if add_shop then
    local shopping = load_list("kitchen_shopping")
    local added = add_items(shopping, split_items(add_shop))
    save_list("kitchen_shopping", shopping)
    return #added == 0 and "Это уже в списке покупок." or ("Добавил в покупки: " .. table.concat(added, ", ") .. ".")
  end
  local bought = text:match("^купил%s*(.+)$") or text:match("^купила%s*(.+)$")
  if bought then
    local items = split_items(bought)
    local fridge = load_list("kitchen_fridge")
    local shopping = load_list("kitchen_shopping")
    add_items(fridge, items); remove_items(shopping, items)
    save_list("kitchen_fridge", fridge); save_list("kitchen_shopping", shopping)
    return "Добавил в холодильник и убрал из покупок: " .. table.concat(items, ", ") .. "."
  end
  local remove_fridge = text:match("^убери из холодильника%s*(.+)$")
  if remove_fridge then
    local fridge = load_list("kitchen_fridge")
    local removed = remove_items(fridge, split_items(remove_fridge))
    save_list("kitchen_fridge", fridge)
    return #removed == 0 and "Не нашёл в холодильнике." or ("Убрал из холодильника: " .. table.concat(removed, ", ") .. ".")
  end
  local remove_shop = text:match("^убери из списка покупок%s*(.+)$")
  if remove_shop then
    local shopping = load_list("kitchen_shopping")
    local removed = remove_items(shopping, split_items(remove_shop))
    save_list("kitchen_shopping", shopping)
    return #removed == 0 and "Не нашёл в списке покупок." or ("Убрал из покупок: " .. table.concat(removed, ", ") .. ".")
  end
  return nil
end
return {
  init = function() jarvis.status("Кухня готова") end,
  command = function(text)
    local t = trim(tostring(text or "")):lower():gsub("ё", "е")
    return handle({}, t)
  end,
  voice_command = function(req)
    local t = trim(tostring(req.text or "")):lower():gsub("ё", "е")
    local answer = handle({}, t)
    if answer == nil then return { status = "declined" } end
    return { status = "handled", answer = answer }
  end,
  tools = {
    { name = "kitchen_add", description = "Добавить продукты в холодильник.", parameters = { type="object", properties={ items={type="string"} }, required={"items"} }, handler=function(args) return want_from_kitchen(args) end },
    { name = "kitchen_suggest", description = "Предложить блюда из остатков с учётом КБЖУ.", parameters = { type="object", properties={} }, handler=function() return suggest() end },
    { name = "kitchen_shopping", description = "Показать список покупок.", parameters = { type="object", properties={} }, handler=function() return "Купить: " .. list_text(load_list("kitchen_shopping")) .. "." end },
  },
}
