-- Jarvis Bridge: команды для телефона.
-- Прямой вызов телефона — только для «Найди телефон».
-- Остальные действия передаются через журнал панели: телефон сам его опрашивает,
-- поэтому VPN на телефоне (Rabbit Hole и т.п.) не мешает.

local function clip(s, max)
    if #s > max then return s:sub(1, max) end
    return s
end

-- Маркеры в журнал не пишем: на 0.11.9 API журнала для Lua может быть недоступен.
-- Телефон сам читает текст команды из /api/journal.

local function direct_find()
    local host = tostring(jarvis.settings.phone_host or ""):gsub("^%s+", ""):gsub("%s+$", "")
    local port = tonumber(jarvis.settings.phone_port) or 8765
    local token = tostring(jarvis.settings.token or "")
    if host ~= "" and token ~= "" then
        local url = "http://" .. host .. ":" .. tostring(port) .. "/find?token=" .. jarvis.urlencode(token)
        pcall(jarvis.fetch, url, { timeout_ms = 1200 })
    end
end

local function phone_has_app(name)
    local host = tostring(jarvis.settings.phone_host or ""):gsub("^%s+", ""):gsub("%s+$", "")
    local port = tonumber(jarvis.settings.phone_port) or 8765
    local token = tostring(jarvis.settings.token or "")
    if host == "" or token == "" or name == nil or name == "" then return false end
    local url = "http://" .. host .. ":" .. tostring(port) .. "/app?token="
        .. jarvis.urlencode(token) .. "&name=" .. jarvis.urlencode(name)
    local ok, res = pcall(jarvis.fetch, url, { timeout_ms = 1500 })
    if not ok or not res or not res.ok or res.status ~= 200 then return false end
    local okj, data = pcall(jarvis.json.decode, res.body or "")
    return okj and data and data.app == true
end

local function find_phone()
    direct_find()
    return "Ищу телефон."
end

local triggers = {
    ["найди телефон"] = true,
    ["найди мой телефон"] = true,
    ["где телефон"] = true,
    ["поищи телефон"] = true,
    ["позвони на телефон"] = true,
}

local function handle_command(text)
    if text == "статус" or text == "статус телефона" or text == "мой статус" then
        return "Проверяю статус."
    end
    local status = text:match("^скажи статус[%s:%-—]+(.+)$")
        or text:match("^скажи статус%s+(.+)$")
    if status then
        return status
    end
    local clip = text:match("^положи в буфер[%s:%-—]+(.+)$")
        or text:match("^скопируй в буфер[%s:%-—]+(.+)$")
    if clip then
        return "Скопировал в буфер."
    end
    local kcal, protein, fat, carbs = text:match("^кбжу[%s:%-—]+(%d+)[,%s]+(%d+)[,%s]+(%d+)[,%s]+(%d+)$")
    if kcal then
        local ok, res = pcall(jarvis.plugins.call, "kbju-state", "kbju_add", {
            kcal = tonumber(kcal), p = tonumber(protein), f = tonumber(fat), c = tonumber(carbs)
        })
        if ok and type(res) == "table" and res.ok and type(res.result) == "table" then
            return tostring(res.result.text or "Добавил КБЖУ.")
        end
        return "Не удалось добавить КБЖУ."
    end
    local spoken = text:match("^произнеси[%s:%-—]+(.+)$")
        or text:match("^скажи ровно[%s:%-—]+(.+)$")
    if spoken then
        return spoken
    end
    if triggers[text] then
        return find_phone()
    end

    local arg = text:match("^скажи на телефоне%s+(.+)$")
        or text:match("^скажи в телефоне%s+(.+)$")
    if arg then
        return "Передал на телефон."
    end

    arg = text:match("^покажи уведомление%s+(.+)$")
        or text:match("^покажи на телефоне уведомление%s+(.+)$")
    if arg then
        return "Покажу уведомление."
    end

    arg = text:match("^открой на телефоне%s+(.+)$")
        or text:match("^открой в телефоне%s+(.+)$")
    if arg then
        return "Открываю на телефоне."
    end
    arg = text:match("^открой приложение%s+(.+)$")
        or text:match("^запусти приложение%s+(.+)$")
    if arg then
        return "Открываю приложение."
    end

    arg = text:match("^открой канал%s+(.+)$")
        or text:match("^открой ютуб канал%s+(.+)$")
        or text:match("^открой youtube канал%s+(.+)$")
    if arg then
        return "Открываю канал."
    end

    arg = text:match("^позвони на телефоне%s+(.+)$")
        or text:match("^позвони в телефоне%s+(.+)$")
        or text:match("^позвони%s+(.+)$")
        or text:match("^набери%s+(.+)$")
    if arg and not arg:find("телефон", 1, true) then
        return "Звоню."
    end


    arg = text:match("^открой%s+(.+)$") or text:match("^запусти%s+(.+)$")
    if arg then
        return "Открываю."
    end

    if text == "включи фонарик" or text == "включи фонарик на телефоне" then
        return "Включаю фонарик."
    end
    if text == "выключи фонарик" or text == "выключи фонарик на телефоне" then
        return "Выключаю фонарик."
    end
    return nil
end

return {
    init = function()
        jarvis.status("Готов выполнять команды телефона")
    end,
    command = handle_command,
    voice_command = function(req)
        local answer = handle_command(tostring(req.text or ""))
        if answer == nil then
            return { status = "declined" }
        end
        return { status = "handled", answer = answer }
    end,
}
