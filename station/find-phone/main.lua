-- Jarvis Bridge: команды для телефона.
-- Прямой вызов телефона — только для «Найди телефон».
-- Остальные действия передаются через журнал панели: телефон сам его опрашивает,
-- поэтому VPN на телефоне (Rabbit Hole и т.п.) не мешает.

local function clip(s, max)
    if #s > max then return s:sub(1, max) end
    return s
end

local function mark(message)
    pcall(jarvis.journal.append, clip(message, 500), "Телефон")
end

local function direct_find()
    local host = tostring(jarvis.settings.phone_host or ""):gsub("^%s+", ""):gsub("%s+$", "")
    local port = tonumber(jarvis.settings.phone_port) or 8765
    local token = tostring(jarvis.settings.token or "")
    if host ~= "" and token ~= "" then
        local url = "http://" .. host .. ":" .. tostring(port) .. "/find?token=" .. jarvis.urlencode(token)
        pcall(jarvis.fetch, url, { timeout_ms = 1200 })
    end
end

local function find_phone()
    mark("JB|find")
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

return {
    init = function()
        jarvis.status("Готов выполнять команды телефона")
    end,
    command = function(text)
        if triggers[text] then
            return find_phone()
        end

        local arg = text:match("^скажи на телефоне%s+(.+)$")
            or text:match("^скажи в телефоне%s+(.+)$")
        if arg then
            mark("JB|say|" .. clip(arg, 450))
            return "Передал на телефон."
        end

        arg = text:match("^покажи уведомление%s+(.+)$")
            or text:match("^покажи на телефоне уведомление%s+(.+)$")
        if arg then
            mark("JB|notify|" .. clip(arg, 450))
            return "Покажу уведомление."
        end

        arg = text:match("^открой на телефоне%s+(.+)$")
            or text:match("^открой в телефоне%s+(.+)$")
        if arg then
            mark("JB|open|" .. clip(arg, 450))
            return "Открываю на телефоне."
        end

        if text == "включи фонарик" or text == "включи фонарик на телефоне" then
            mark("JB|flash|on")
            return "Включаю фонарик."
        end
        if text == "выключи фонарик" or text == "выключи фонарик на телефоне" then
            mark("JB|flash|off")
            return "Выключаю фонарик."
        end
        return nil
    end,
}
