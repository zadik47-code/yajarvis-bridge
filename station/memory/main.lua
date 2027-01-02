-- Долговременная память: факты о пользователе и заметки.
local function trim(s) return (tostring(s or ""):gsub("^%s+", ""):gsub("%s+$", "")) end
local function lower(s) return trim(tostring(s or "")):lower():gsub("ё", "е") end
local function now_ms()
  if type(jarvis) == "table" and type(jarvis.now) == "function" then
    local ok, v = pcall(jarvis.now); if ok and type(v) == "number" then return v end
  end
  return nil
end
local function setting(key, default)
  if type(jarvis) == "table" and type(jarvis.settings) == "table" then
    local v = jarvis.settings[key]
    if v ~= nil then return v end
  end
  return default
end
local function bool_setting(key, default)
  local v = setting(key, default)
  return v == true or v == 1 or v == "1" or v == "true"
end
local function embedding_model()
  local v = trim(tostring(setting("embedding_model", "gemini-embedding-001")))
  return v ~= "" and v or "gemini-embedding-001"
end
local function embedding_dimensions()
  local n = tonumber(setting("embedding_dimensions", 256)) or 256
  if n < 64 then n = 64 end
  if n > 768 then n = 768 end
  return math.floor(n)
end
local function cosine(a, b)
  if type(a) ~= "table" or type(b) ~= "table" or #a == 0 or #a ~= #b then return nil end
  local dot, na, nb = 0, 0, 0
  for i = 1, #a do
    local x, y = tonumber(a[i]) or 0, tonumber(b[i]) or 0
    dot = dot + x * y; na = na + x * x; nb = nb + y * y
  end
  if na <= 0 or nb <= 0 then return nil end
  return dot / math.sqrt(na * nb)
end
local function gemini_embed(text)
  if not bool_setting("semantic", true) then return nil end
  local key = trim(tostring(setting("embedding_key", "")))
  if key == "" then return nil end
  if type(jarvis) ~= "table" or type(jarvis.fetch) ~= "function" or type(jarvis.json) ~= "table" then return nil end
  local payload = {
    model = "models/" .. embedding_model(),
    content = { parts = { { text = trim(tostring(text or "")) } } },
    outputDimensionality = embedding_dimensions(),
  }
  local ok_enc, body = pcall(jarvis.json.encode, payload)
  if not ok_enc then return nil end
  local url = "https://generativelanguage.googleapis.com/v1beta/models/" .. embedding_model() .. ":embedContent"
  local ok, res = pcall(jarvis.fetch, url, {
    method = "POST",
    headers = { ["Content-Type"] = "application/json", ["x-goog-api-key"] = key },
    body = body, timeout_ms = 20000,
  })
  if not ok or type(res) ~= "table" or res.ok ~= true then return nil end
  local ok_js, data = pcall(jarvis.json.decode, res.body or "")
  if not ok_js or type(data) ~= "table" then return nil end
  local vals = data.embedding and data.embedding.values
  if type(vals) ~= "table" or #vals == 0 then return nil end
  return vals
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
local function load_facts()
  local v = store_get("memory_facts")
  if type(v) ~= "table" then return {} end
  return v
end
local function save_facts(facts)
  while #facts > 300 do table.remove(facts, 1) end
  store_set("memory_facts", facts)
end
local function add_fact(text, tags)
  text = trim(text)
  if text == "" then return "Пустой факт." end
  local facts = load_facts()
  local needle = lower(text)
  for _, f in ipairs(facts) do
    if lower(f.text) == needle then return "Я это уже помню." end
  end
  local emb = gemini_embed(text)
  local tag = trim(tags or ""); if tag == "" then tag = "profile" end
  facts[#facts + 1] = { text = text, at = now_ms() or 0, tags = tag, embedding = emb }
  save_facts(facts)
  return "Запомнил: " .. text
end
local function words(s)
  local out = {}
  for w in lower(s):gmatch("[^%s,%.%;:%!%?%(%)%[%]%-]+") do
    if #w >= 3 then out[#out + 1] = w end
  end
  return out
end
local function matches(fact, query)
  local hay = lower(fact)
  local ws = words(query)
  if #ws == 0 then return hay:find(lower(query), 1, true) ~= nil end
  for _, w in ipairs(ws) do if hay:find(w, 1, true) then return true end end
  return false
end
local function add_document(text)
  text = trim(text)
  if text == "" then return "Пустой документ." end
  local chunks, current = {}, {}
  local size = 0
  for line in (text .. "\n"):gmatch("(.-)\n") do
    local line_len = #line + 1
    if size > 0 and size + line_len > 1200 then
      chunks[#chunks + 1] = table.concat(current, "\n")
      current, size = {}, 0
    end
    current[#current + 1] = line; size = size + line_len
  end
  if size > 0 then chunks[#chunks + 1] = table.concat(current, "\n") end
  if #chunks == 0 then chunks[1] = text end
  local added, dedup = 0, 0
  for _, chunk in ipairs(chunks) do
    local before = #load_facts()
    local res = add_fact(chunk, "document")
    local after = #load_facts()
    if after > before then added = added + 1 else dedup = dedup + 1 end
  end
  return "Запомнил документ: " .. added .. " фрагментов" .. (dedup > 0 and (", " .. dedup .. " уже были") or "") .. "."
end

local function recall(query, limit, tag)
  local facts = load_facts()
  local want_tag = lower(tag or "")
  local function tag_ok(f)
    if want_tag == "" or want_tag == "all" then return true end
    local ft = lower(f.tags or "")
    if ft == want_tag then return true end
    if want_tag == "profile" and (ft == "" or ft == "profile") then return true end
    return false
  end
  if #facts == 0 then return "Память пуста." end
  query = trim(query)
  limit = math.max(1, math.min(50, tonumber(limit) or 8))
  if query == "" then
    local lines = {}
    for i = #facts, 1, -1 do
      if tag_ok(facts[i]) then lines[#lines + 1] = "• " .. tostring(facts[i].text) end
      if #lines >= limit then break end
    end
    return "Я помню:\n" .. table.concat(lines, "\n")
  end
  local qvec = gemini_embed(query)
  if qvec then
    local scored = {}
    for i = #facts, 1, -1 do
      if tag_ok(facts[i]) then
        local score = cosine(qvec, facts[i].embedding)
        if score and score >= 0.25 then scored[#scored + 1] = { score = score, text = facts[i].text } end
      end
    end
    table.sort(scored, function(a, b) return a.score > b.score end)
    if #scored > 0 then
      local lines = {}
      for i = 1, math.min(#scored, limit) do lines[#lines + 1] = "• " .. tostring(scored[i].text) end
      return "Из памяти (по смыслу):\n" .. table.concat(lines, "\n")
    end
  end
  local found = {}
  for i = #facts, 1, -1 do
    if tag_ok(facts[i]) and matches(facts[i].text, query) then
      found[#found + 1] = "• " .. tostring(facts[i].text)
      if #found >= limit then break end
    end
  end
  if #found == 0 then return "В памяти нет подходящих фактов." end
  return "Из памяти:\n" .. table.concat(found, "\n")
end
local function forget(query)
  query = trim(query)
  if query == "" then return "Что забыть?" end
  local facts = load_facts()
  local kept, removed = {}, 0
  for _, f in ipairs(facts) do
    if matches(f and tostring(f.text or ""), query) then removed = removed + 1 else kept[#kept + 1] = f end
  end
  if removed == 0 then return "Не нашёл такой факт." end
  save_facts(kept)
  return "Забыл: " .. removed .. "."
end
local function backup_to_telegram()
  if type(jarvis) ~= "table" or type(jarvis.plugins) ~= "table" or type(jarvis.plugins.call) ~= "function" then
    return "Интерфейс плагинов недоступен."
  end
  local facts = load_facts()
  local out = {}
  for _, f in ipairs(facts) do
    out[#out + 1] = { text = f.text, at = f.at, tags = f.tags }
  end
  local payload = { version = 1, exported_at = now_ms() or 0, facts = out }
  local ok_enc, body = pcall(jarvis.json.encode, payload)
  if not ok_enc or type(body) ~= "string" then return "Не удалось собрать резервную копию." end
  local filename = "jarvis-memory-" .. tostring(now_ms() or "backup") .. ".json"
  local ok, res = pcall(jarvis.plugins.call, "tg-sender", "send_document", {
    filename = filename, content = body, caption = "Резервная копия памяти Джарвиса",
  }, { timeout_ms = 20000 })
  if not ok or type(res) ~= "table" or res.ok ~= true then
    return "Не удалось отправить файл в Telegram."
  end
  return "Отправил резервную копию памяти в Telegram: " .. tostring(#out) .. " записей."
end
local function reindex()
  if trim(tostring(setting("embedding_key", ""))) == "" then return "Не задан Gemini-ключ." end
  local facts = load_facts()
  local done, failed = 0, 0
  for _, fact in ipairs(facts) do
    if type(fact.embedding) ~= "table" or #fact.embedding == 0 then
      local emb = gemini_embed(fact.text)
      if emb then fact.embedding = emb; done = done + 1 else failed = failed + 1 end
    end
  end
  save_facts(facts)
  return "Пересчитал память: " .. done .. " обновлено" .. (failed > 0 and (", " .. failed .. " ошибок") or "") .. "."
end
local function handle(text)
  local raw = trim(tostring(text or ""))
  local t = lower(raw)
  local doc_prefix = "запомни документ"
  if t:sub(1, #doc_prefix) == doc_prefix then
    local body = trim(raw:sub(#doc_prefix + 1)):gsub("^[%s:%-—,]+", "")
    return add_document(body)
  end
  if t == "пересчитай память" or t == "обнови память" then return reindex() end
  if t:find("бэкап памяти", 1, true) or t:find("сохрани память", 1, true)
      or t:find("резервная копия памяти", 1, true) then
    return backup_to_telegram()
  end
  local prefix = t:match("^запомни")
  if prefix then
    local fact = trim(raw:sub(#prefix + 1))
    fact = fact:gsub("^[%s:%-—,]+", "")
    return add_fact(fact)
  end
  prefix = t:match("^забудь")
  if prefix then
    local q = trim(raw:sub(#prefix + 1)):gsub("^[%s:%-—,]+", "")
    return forget(q)
  end
  if t == "что ты обо мне знаешь" or t == "что ты знаешь обо мне" or t == "мой профиль"
      or t == "что ты помнишь" or t == "что ты помнишь обо мне" then
    return recall("", 20)
  end
  if t:find("что мы обсуждали", 1, true) or t:find("о чем мы говорили", 1, true)
      or t:find("о чём мы говорили", 1, true) then
    local q = t:match("^.*с%s+(.+)$") or t:match("^.*про%s+(.+)$") or ""
    return recall(q, 10, "business")
  end
  local q = t:match("^что ты помнишь про%s+(.+)$") or t:match("^что ты помнишь о%s+(.+)$")
      or t:match("^что ты знаешь про%s+(.+)$") or t:match("^что ты знаешь о%s+(.+)$")
      or t:match("^найди в памяти%s+(.+)$")
  if q then return recall(q, 10) end
  return nil
end
return {
  init = function() jarvis.status("Память готова") end,
  command = handle,
  voice_command = function(req)
    local answer = handle(req.text)
    if answer == nil then return { status = "declined" } end
    return { status = "handled", answer = answer }
  end,
  tools = {
    { name = "memory_save", description = "Запомнить долговременный факт о пользователе, предпочтение, цель или заметку. Вызывай автоматически, когда пользователь сообщает устойчивый факт о себе, даже без слова «запомни».", parameters = { type="object", properties={ text={type="string"}, tags={type="string"} }, required={"text"} }, handler=function(args) return add_fact(args.text, args.tags) end },
    { name = "memory_recall", description = "Найти в памяти факты по запросу.", parameters = { type="object", properties={ query={type="string"}, limit={type="number"}, tag={type="string"} }, required={"query"} }, handler=function(args) return recall(args.query, args.limit, args.tag) end },
    { name = "memory_list", description = "Показать факты из памяти.", parameters = { type="object", properties={} }, handler=function() return recall("", 30) end },
    { name = "memory_forget", description = "Забыть факты по запросу.", parameters = { type="object", properties={ query={type="string"} }, required={"query"} }, handler=function(args) return forget(args.query) end },
    { name = "memory_add_document", description = "Сохранить текст документа в память фрагментами.", parameters = { type="object", properties={ text={type="string"} }, required={"text"} }, handler=function(args) return add_document(args.text) end },
    { name = "memory_reindex", description = "Пересчитать эмбеддинги памяти.", parameters = { type="object", properties={} }, handler=function() return reindex() end },
    { name = "memory_backup", description = "Отправить резервную копию памяти файлом в Telegram.", parameters = { type="object", properties={} }, handler=function() return backup_to_telegram() end },
  },
}
