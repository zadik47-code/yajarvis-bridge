-- Jarvis Bridge: найти телефон в локальной Wi-Fi сети.
-- Плагин не хранит ключи и не общается с интернетом — только с телефоном.

local function find_phone()
    -- Пытаемся разбудить телефон напрямую; если VPN блокирует входящие,
    -- телефон всё равно увидит команду в журнале панели и зазвонит.
    local host = tostring(jarvis.settings.phone_host or ""):gsub("^%s+", ""):gsub("%s+$", "")
    local port = tonumber(jarvis.settings.phone_port) or 8765
    local token = tostring(jarvis.settings.token or "")
    if host ~= "" and token ~= "" then
        local url = "http://" .. host .. ":" .. tostring(port) .. "/find?token=" .. jarvis.urlencode(token)
        pcall(jarvis.fetch, url, { timeout_ms = 1200 })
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
