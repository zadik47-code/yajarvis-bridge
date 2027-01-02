-- Дождь и белый шум на Станции. Звук идёт через штатный музыкальный аудиоканал.
local RAIN = "https://boxradio-edge-00.streamafrica.net/rain"
local WHITE = "https://a2.asurahosting.com:7890/radio.mp3"
local DEFAULT_MINUTES = 30

local stop_timer = nil
local fade_timer = nil
local current_kind = "rain"

local function track(value)
    return string.format("%.1f", value)
end

local function parse_minutes(text)
    local n = text:lower()
    local minutes = n:match("(%d+)%s*мин")
        or n:match("(%d+)%s*минут")
    if minutes then return math.max(1, math.min(600, tonumber(minutes) or DEFAULT_MINUTES)) end
    local hours = n:match("(%d+)%s*час")
    if hours then return math.max(1, math.min(600, (tonumber(hours) or 0) * 60)) end
    if n:find("полчаса", 1, true) then return 30 end
    if n:find("час", 1, true) then return 60 end
    if n:find("ночь", 1, true) or n:find("ночи", 1, true) then return 480 end
    return DEFAULT_MINUTES
end

local function stop_audio(keep_message)
    if stop_timer then jarvis.timers.cancel(stop_timer); stop_timer = nil end
    if fade_timer then jarvis.timers.cancel(fade_timer); fade_timer = nil end
    pcall(jarvis.audio.stop)
    if not keep_message then jarvis.status("Тишина") end
end

local function fade_out()
    local step = 0
    if fade_timer then jarvis.timers.cancel(fade_timer) end
    fade_timer = jarvis.timers.every(1000, function()
        step = step + 1
        if step >= 20 then
            stop_audio()
        else
            local gain = 0.475 * (1 - step / 20)
            pcall(jarvis.audio.set_gain, gain)
        end
    end)
end

local function start_audio(kind, minutes)
    current_kind = kind
    stop_audio(true)
    local url = kind == "white" and WHITE or RAIN
    local ok, res = pcall(jarvis.audio.play, url)
    if not ok or not res or not res.ok then
        jarvis.status("Не удалось включить поток")
        return "Не удалось включить звук на Станции."
    end
    pcall(jarvis.audio.set_gain, 0.475)
    jarvis.status(kind == "white" and "Белый шум" or "Дождь")
    stop_timer = jarvis.timers.after(math.max(1, minutes) * 60000, function()
        fade_out()
    end)
    return (kind == "white" and "Включаю белый шум на " or "Включаю дождь на ") .. minutes .. " минут."
end

local function command(text)
    text = tostring(text or ""):lower()
    if text:match("^включи дождь") or text:match("^включи шум") then
        return start_audio("rain", parse_minutes(text))
    end
    if text:match("^включи белый шум") then
        return start_audio("white", parse_minutes(text))
    end
    if text:match("^выключи дождь") or text:match("^выключи белый шум")
            or text:match("^выключи шум") or text:match("^останови дождь")
            or text:match("^останови шум") then
        stop_audio()
        return "Выключаю шум."
    end
    return nil
end

local function status_now()
    local st = jarvis.audio.state() or {}
    local active = st.active == true
    local playing = st.playing == true
    local title = current_kind == "white" and "Белый шум" or "Дождь"
    return {
        playing = playing,
        active = active,
        paused = false,
        proposal = false,
        personal_search = false,
        ["repeat"] = false,
        cur = {
            ID = "sleep-sounds:" .. current_kind,
            Title = title,
            Author = "Jarvis",
            Duration = 0,
            Art = "",
            Url = "",
        },
        pos = st.pos or 0,
        status = playing and ("Играет «" .. title .. "»") or "Сейчас ничего не играет",
    }
end

local function ok_reply(value)
    return { state = status_now(), value = value }
end

function music(req)
    req = type(req) == "table" and req or {}
    local op = tostring(req.op or "")
    if op == "state" then
        return ok_reply(status_now())
    elseif op == "snapshot" then
        return ok_reply({
            source = "sleep-sounds",
            source_name = "Дождь и белый шум",
            playing = (jarvis.audio.state() or {}).playing == true,
            paused = false,
            loading = false,
            track = status_now().cur,
            pos = (jarvis.audio.state() or {}).pos or 0,
            dur = 0,
            queue = 0,
            error = "",
        })
    elseif op == "stop" then
        stop_audio()
        return ok_reply({ ok = true })
    elseif op == "pause" or op == "resume" or op == "play" then
        return { error = "Дождь и белый шум управляются голосом.", state = status_now() }
    end
    return { error = "Неизвестная операция музыкального плагина.", state = status_now() }
end

return {
    init = function()
        jarvis.status("Готов к дождю и белому шуму")
    end,
    command = command,
    music = music,
    voice_command = function(req)
        local answer = command(req.text)
        if answer == nil then return { status = "declined" } end
        return { status = "handled", answer = answer }
    end,
}
