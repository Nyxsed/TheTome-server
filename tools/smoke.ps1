#Requires -Version 7
<#
.SYNOPSIS
    Runs the lobby and round scenario against a running server and prints what the clients receive.
.PARAMETER BaseUrl
    Server address, for example http://localhost:8080
.PARAMETER IdleSeconds
    How long to keep the sockets silent to check that they survive ping/pong.
#>
param(
    [string]$BaseUrl = 'http://localhost:8080',
    [int]$IdleSeconds = 0
)

$ErrorActionPreference = 'Stop'
$wsUrl = ($BaseUrl -replace '^http', 'ws') + '/ws'

function Invoke-Api($Method, $Path, $Body, $Token) {
    $request = @{ Method = $Method; Uri = "$BaseUrl$Path" }
    if ($Body) { $request.Body = $Body | ConvertTo-Json -Depth 5; $request.ContentType = 'application/json; charset=utf-8' }
    if ($Token) { $request.Headers = @{ Authorization = "Bearer $Token" } }
    Invoke-RestMethod @request
}

# Returns the next text message, or "closed <code>" when the server closes the socket.
function Receive-Message($Socket) {
    $buffer = [byte[]]::new(16384)
    $stream = [System.IO.MemoryStream]::new()
    $timeout = [System.Threading.CancellationTokenSource]::new(10000)
    do {
        $result = $Socket.ReceiveAsync([ArraySegment[byte]]::new($buffer), $timeout.Token).GetAwaiter().GetResult()
        if ($result.MessageType -eq 'Close') { return "closed $([int]$result.CloseStatus)" }
        $stream.Write($buffer, 0, $result.Count)
    } until ($result.EndOfMessage)
    [System.Text.Encoding]::UTF8.GetString($stream.ToArray())
}

function Connect-Client($Role, $Code, $Token) {
    $socket = [System.Net.WebSockets.ClientWebSocket]::new()
    $null = $socket.ConnectAsync([uri]$wsUrl, [System.Threading.CancellationToken]::None).GetAwaiter().GetResult()
    $hello = @{ type = 'hello'; protocolVersion = 1; role = $Role; roomCode = $Code; token = $Token }
    Send-Message $socket $hello
    $socket
}

function Send-Message($Socket, $Message) {
    $bytes = [System.Text.Encoding]::UTF8.GetBytes(($Message | ConvertTo-Json -Compress))
    $null = $Socket.SendAsync([ArraySegment[byte]]::new($bytes), 'Text', $true, [System.Threading.CancellationToken]::None).GetAwaiter().GetResult()
}

function Show($Title, $Text) { "--- $Title"; $Text }

$room = Invoke-Api Post '/api/v1/rooms' @{ protocolVersion = 1 }
Show 'room' "$($room.roomCode)  $($room.joinUrl)"

$hostSocket = Connect-Client host $room.roomCode $room.hostToken
Show 'host: empty lobby' (Receive-Message $hostSocket)

$anna = Invoke-Api Post "/api/v1/rooms/$($room.roomCode)/players" @{ protocolVersion = 1; name = 'Аня' }
Show 'host: Аня joined' (Receive-Message $hostSocket)

$annaSocket = Connect-Client player $room.roomCode $anna.playerToken
Show 'Аня: own snapshot' (Receive-Message $annaSocket)
Show 'host: Аня online' (Receive-Message $hostSocket)

if ($IdleSeconds -gt 0) {
    # .NET answers pings only while a receive is pending, so keep one open on both sockets
    $pending = foreach ($socket in $hostSocket, $annaSocket) {
        $socket.ReceiveAsync([ArraySegment[byte]]::new([byte[]]::new(16384)), [System.Threading.CancellationToken]::None)
    }
    Start-Sleep -Seconds $IdleSeconds
    Show "after $IdleSeconds idle seconds" "host: $($hostSocket.State), Аня: $($annaSocket.State), unexpected messages: $(@($pending | Where-Object IsCompleted).Count)"
    # The two pending receives would swallow the next message, so start over with new sockets
    $hostSocket.Abort(); $annaSocket.Abort()
    $hostSocket = Connect-Client host $room.roomCode $room.hostToken
    $null = Receive-Message $hostSocket
    $annaSocket = Connect-Client player $room.roomCode $anna.playerToken
    $null = Receive-Message $annaSocket
    do { $state = Receive-Message $hostSocket } until ($state -match '"online":true')
}

$annaAgain = Connect-Client player $room.roomCode $anna.playerToken
Show 'Аня, second tab: snapshot' (Receive-Message $annaAgain)
Show 'Аня, first tab' (Receive-Message $annaSocket)

$boris = Invoke-Api Post "/api/v1/rooms/$($room.roomCode)/players" @{ protocolVersion = 1; name = 'Борис' }
Show 'host: Борис joined' (Receive-Message $hostSocket)
$borisSocket = Connect-Client player $room.roomCode $boris.playerToken
$null = Receive-Message $borisSocket
$null = Receive-Message $hostSocket

$roundId = [guid]::NewGuid().ToString()
$round = @{
    protocolVersion = 1; roundId = $roundId; locale = 'ru'
    assignments = @(
        @{ playerId = $anna.playerId; role = @{ key = 'icon_washerwoman'; name = 'Прачка'; ability = 'Тестовая способность Прачки'; team = 'townsfolk' } }
        @{ playerId = $boris.playerId; role = @{ key = 'icon_imp'; name = 'Черт'; ability = 'Тестовая способность Черта'; team = 'demon' } }
    )
}
$sent = Invoke-Api Put "/api/v1/rooms/$($room.roomCode)/round" $round $room.hostToken
Show 'host: round sent' "number $($sent.number), revision $($sent.revision)"
Show 'Аня: her role only' (Receive-Message $annaAgain)
Show 'Борис: his role only' (Receive-Message $borisSocket)
Show 'host: roles delivered' (Receive-Message $hostSocket)

Send-Message $annaAgain @{ type = 'role.revealed'; protocolVersion = 1; roundId = $roundId; revision = 1 }
Show 'host: Аня has seen the role' (Receive-Message $hostSocket)

$null = Invoke-Api Delete "/api/v1/rooms/$($room.roomCode)/round" $null $room.hostToken
Show 'Аня: new game' (Receive-Message $annaAgain)

$null = Invoke-Api Delete "/api/v1/rooms/$($room.roomCode)" $null $room.hostToken
Show 'Аня: room closed' (Receive-Message $annaAgain)
Show 'Аня: socket' (Receive-Message $annaAgain)
