#Requires -Version 7
<#
.SYNOPSIS
    Plays the storyteller's app by hand, to test the player page.
.DESCRIPTION
    create  new room, prints the join link
    script  send the script: the test roles and a wiki link
    list    who has joined, who is online, who has seen the role
    deal    new round: random test roles for everybody
    change  another role for one player (-Name), the others keep theirs
    new     "new game": everybody goes back to waiting
    kick    remove a player (-Name)
    close   close the room

    The room and its host token are kept in a file in the temp folder between calls.
    The role texts are made up for testing.
.EXAMPLE
    pwsh -File tools/dev-host.ps1 create
    pwsh -File tools/dev-host.ps1 deal -Locale en
    pwsh -File tools/dev-host.ps1 change -Name Anna
#>
param(
    [Parameter(Mandatory, Position = 0)]
    [ValidateSet('create', 'script', 'list', 'deal', 'change', 'new', 'kick', 'close')]
    [string]$Command,
    [string]$Name,
    [ValidateSet('ru', 'en')]
    [string]$Locale = 'ru',
    [string]$BaseUrl = 'http://localhost:8080',
    [string]$StateFile = (Join-Path ([System.IO.Path]::GetTempPath()) 'thetome-dev-host.json')
)

$ErrorActionPreference = 'Stop'

$testRoles = @(
    @{ key = 'icon_washerwoman'; team = 'townsfolk'; ru = 'Прачка'; en = 'Washerwoman' }
    @{ key = 'icon_chef'; team = 'townsfolk'; ru = 'Повар'; en = 'Chef' }
    @{ key = 'icon_empath'; team = 'townsfolk'; ru = 'Эмпат'; en = 'Empath' }
    @{ key = 'icon_fortuneteller'; team = 'townsfolk'; ru = 'Гадалка'; en = 'Fortune Teller' }
    @{ key = 'icon_butler'; team = 'outsider'; ru = 'Дворецкий'; en = 'Butler' }
    @{ key = 'icon_poisoner'; team = 'minion'; ru = 'Отравитель'; en = 'Poisoner' }
    @{ key = 'icon_imp'; team = 'demon'; ru = 'Черт'; en = 'Imp' }
    @{ key = 'icon_beggar'; team = 'traveller'; alignment = 'good'; ru = 'Очень длинное название роли'; en = 'A Very Long Character Name' }
)

function New-TestRole($Role) {
    $title = $Role[$Locale]
    $ability = $Locale -eq 'ru' ?
        "Тестовая способность роли «$title». Каждую ночь✳ выберите игрока: это нужно только для проверки переноса длинного текста на узком экране." :
        "Test ability of $title. Each night, choose a player: this text only checks how a long ability wraps on a narrow screen."
    @{ key = $Role.key; name = $title; ability = $ability; team = $Role.team; alignment = $Role.alignment }
}

function Get-State {
    if (-not (Test-Path $StateFile)) { throw "No room yet. Run: dev-host.ps1 create" }
    Get-Content $StateFile -Raw | ConvertFrom-Json -AsHashtable
}

function Set-State($State) { $State | ConvertTo-Json -Depth 6 | Set-Content $StateFile }

function Invoke-Api($State, $Method, $Path, $Body) {
    $request = @{ Method = $Method; Uri = "$($State.baseUrl)/api/v1/rooms$Path" }
    if ($Body) { $request.Body = $Body | ConvertTo-Json -Depth 6; $request.ContentType = 'application/json; charset=utf-8' }
    if ($State.hostToken) { $request.Headers = @{ Authorization = "Bearer $($State.hostToken)" } }
    Invoke-RestMethod @request
}

# The player list is only available as a host snapshot over WebSocket
function Get-Snapshot($State) {
    $socket = [System.Net.WebSockets.ClientWebSocket]::new()
    $timeout = [System.Threading.CancellationTokenSource]::new(10000)
    try {
        $uri = [uri](($State.baseUrl -replace '^http', 'ws') + '/ws')
        $null = $socket.ConnectAsync($uri, $timeout.Token).GetAwaiter().GetResult()
        $hello = @{ type = 'hello'; protocolVersion = 1; role = 'host'; roomCode = $State.code; token = $State.hostToken } | ConvertTo-Json -Compress
        $bytes = [System.Text.Encoding]::UTF8.GetBytes($hello)
        $null = $socket.SendAsync([ArraySegment[byte]]::new($bytes), 'Text', $true, $timeout.Token).GetAwaiter().GetResult()

        $buffer = [byte[]]::new(16384)
        $stream = [System.IO.MemoryStream]::new()
        do {
            $result = $socket.ReceiveAsync([ArraySegment[byte]]::new($buffer), $timeout.Token).GetAwaiter().GetResult()
            if ($result.MessageType -eq 'Close') { throw "The server closed the connection: $([int]$result.CloseStatus)" }
            $stream.Write($buffer, 0, $result.Count)
        } until ($result.EndOfMessage)
        $message = [System.Text.Encoding]::UTF8.GetString($stream.ToArray()) | ConvertFrom-Json
        if ($message.type -ne 'host.snapshot') { throw "Unexpected answer: $($message.code) $($message.message)" }
        $message
    }
    finally { $socket.Abort(); $socket.Dispose() }
}

function Find-Player($Snapshot) {
    if (-not $Name) { throw 'Pass the player: -Name <name>' }
    $player = $Snapshot.players | Where-Object name -EQ $Name
    if (-not $player) { throw "No player '$Name'. Players: $($Snapshot.players.name -join ', ')" }
    $player
}

function Send-Round($State) {
    $assignments = @($State.assignments.GetEnumerator() | ForEach-Object { @{ playerId = $_.Key; role = $_.Value } })
    $body = @{ protocolVersion = 1; roundId = $State.roundId; locale = $State.locale; assignments = $assignments }
    $sent = Invoke-Api $State Put "/$($State.code)/round" $body
    "Round $($sent.number), revision $($sent.revision), roles sent: $($assignments.Count)"
}

if ($Command -eq 'create') {
    $state = @{ baseUrl = $BaseUrl.TrimEnd('/') }
    $room = Invoke-Api $state Post '' @{ protocolVersion = 1 }
    $state += @{ code = $room.roomCode; hostToken = $room.hostToken }
    Set-State $state
    "Room $($room.roomCode)"
    "Join link: $($room.joinUrl)"
    "Several players in one browser: $($room.joinUrl)?seat=2, ?seat=3 and so on"
    return
}

$state = Get-State
switch ($Command) {
    'script' {
        $wiki = $Locale -eq 'ru' ? 'https://botc.1nv.is/wiki/' : 'https://wiki.bloodontheclocktower.com/'
        $body = @{
            protocolVersion = 1; locale = $Locale; name = 'Trouble Brewing'; wikiUrl = "${wiki}Trouble_Brewing"
            roles = @($testRoles | ForEach-Object { New-TestRole $_ })
        }
        $null = Invoke-Api $state Put "/$($state.code)/script" $body
        'Script sent'
    }
    'list' {
        $snapshot = Get-Snapshot $state
        $round = $snapshot.round ? "round $($snapshot.round.number), revision $($snapshot.round.revision)" : 'waiting'
        "Room $($state.code): $round, players: $($snapshot.players.Count)"
        $snapshot.players | Format-Table name, online, hasRole, seen | Out-String | ForEach-Object TrimEnd
    }
    'deal' {
        $snapshot = Get-Snapshot $state
        if (-not $snapshot.players) { throw 'Nobody has joined yet' }
        $deck = @($testRoles | Get-Random -Count $testRoles.Count)
        $state.roundId = [guid]::NewGuid().ToString()
        $state.locale = $Locale
        $state.assignments = @{}
        $index = 0
        foreach ($player in $snapshot.players) {
            $state.assignments[$player.playerId] = New-TestRole $deck[$index++ % $deck.Count]
        }
        Send-Round $state
        Set-State $state
    }
    'change' {
        if (-not $state.roundId) { throw 'No round yet. Run: dev-host.ps1 deal' }
        $snapshot = Get-Snapshot $state
        $player = Find-Player $snapshot
        # drop players who have left, the server rejects unknown ids
        foreach ($id in @($state.assignments.Keys)) {
            if ($id -notin $snapshot.players.playerId) { $state.assignments.Remove($id) }
        }
        $Locale = $state.locale
        $current = $state.assignments[$player.playerId].key
        $state.assignments[$player.playerId] = New-TestRole ($testRoles | Where-Object { $_.key -ne $current } | Get-Random)
        Send-Round $state
        Set-State $state
    }
    'new' {
        $null = Invoke-Api $state Delete "/$($state.code)/round"
        $state.Remove('roundId'); $state.Remove('assignments')
        Set-State $state
        'Everybody is waiting for a new game'
    }
    'kick' {
        $player = Find-Player (Get-Snapshot $state)
        $null = Invoke-Api $state Delete "/$($state.code)/players/$($player.playerId)"
        "Removed $($player.name)"
    }
    'close' {
        $null = Invoke-Api $state Delete "/$($state.code)"
        Remove-Item $StateFile
        'Room closed'
    }
}
