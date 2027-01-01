-- Jarvis Bridge: найти телефон в локальной Wi-Fi сети.
-- Плагин не хранит ключи и не общается с интернетом — только с телефоном.

local function find_phone()
    local host = tostring(jarvis.settings.phone_host or ""):gsub("^%s+", ""):gsub("%s+$", "")
    local port = tonumber(jarvis.settings.phone_port) or 8765
    local token = tostring(jarvis.settings.token or "")
    if host == "" then
        return "Не указан IP телефона в настройках плагина."
    end
    if token == "" then
        return "Не указан токен поиска в настройках плагина."
    end
    local url = "http://" .. host .. ":" .. tostring(port) .. "/find?token=" .. jarvis.urlencode(token)
    local ok_call, res = pcall(jarvis.fetch, url, { timeout_ms = 4000 })
    if not ok_call then
        return "Не смог связаться с телефоном. Проверь Wi-Fi и службу поиска."
    end
    if not res.ok then
        if res.status == 403 then
            return "Телефон отклонил токен. Обнови токен в настройках плагина."
        end
        return "Телефон ответил ошибкой " .. tostring(res.status) .. "."
    end
    return "Ищу телефон."
end

local triggers = {
    ["найди телефон"] = true,
    ["найди мой телефон"] = true,
    ["где телефон"] = true,
    ["поищи телефон"] = true,
}

return {
    init = function()
        jarvis.status("Готов искать телефон")
    end,
    command = function(text)
        if triggers[text] then
            return find_phone()
        end
        return nil
    end,
}
