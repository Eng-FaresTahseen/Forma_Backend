# Checks the path to the database WITHOUT logging in. Sends no user name or password, prints none.
# Run from the project root (the folder with pom.xml).

$url = $env:DATABASE_URL
$from = "shell environment variable (it overrides .env)"
if (-not $url -and (Test-Path .env)) {
    $line = Get-Content .env | Where-Object { $_ -match '^\s*DATABASE_URL\s*[=:]' } | Select-Object -Last 1
    if ($line) { $url = ($line -replace '^\s*DATABASE_URL\s*[=:]\s*', '').Replace('\', '').Trim(); $from = ".env" }
}
if ($url -notmatch '^jdbc:postgresql://(?:[^@/]*@)?([^:/?@]+)(?::(\d+))?') {
    Write-Host "DATABASE_URL is missing or does not start with jdbc:postgresql://"; exit 1
}
$dbHost = $Matches[1]
$port = if ($Matches[2]) { [int]$Matches[2] } else { 5432 }
$sslmode = if ($url -match '[?&]sslmode=([A-Za-z-]+)') { $Matches[1] } else { "not set (driver default: prefer)" }
Write-Host "Source  : $from"
Write-Host "Host    : $dbHost"
Write-Host "Port    : $port"
Write-Host "sslmode : $sslmode"

try {
    $ips = [System.Net.Dns]::GetHostAddresses($dbHost)
    Write-Host "1. DNS OK: $($ips -join ', ')"
} catch { Write-Host "1. DNS FAILED"; exit 1 }

foreach ($i in 1..5) {
    $client = New-Object System.Net.Sockets.TcpClient
    $step = "TCP connect"
    $clock = [System.Diagnostics.Stopwatch]::StartNew()
    try {
        if (-not $client.ConnectAsync($dbHost, $port).Wait(10000)) { throw "timed out" }
        $stream = $client.GetStream()
        $stream.ReadTimeout = 10000
        $stream.WriteTimeout = 10000

        $step = "PostgreSQL SSL request"
        [byte[]]$request = 0, 0, 0, 8, 4, 210, 22, 47
        $stream.Write($request, 0, $request.Length)
        $answer = $stream.ReadByte()
        if ($answer -ne 83) { throw "server did not accept SSL (answer $answer)" }

        $step = "TLS handshake"
        # The certificate is not verified here: this only measures the network path.
        $ssl = New-Object System.Net.Security.SslStream($stream, $false, { $true })
        $ssl.AuthenticateAsClient($dbHost)
        Write-Host "Try $i : OK in $($clock.ElapsedMilliseconds) ms ($($ssl.SslProtocol))"
    } catch {
        Write-Host "Try $i : FAILED at $step after $($clock.ElapsedMilliseconds) ms - $($_.Exception.GetBaseException().Message)"
    } finally {
        $client.Close()
    }
    Start-Sleep -Seconds 2
}
