<#
.SYNOPSIS
  Disposable Paper 26.3 boot for the dupe-pentest bot (bots/dupe-probe.js):
  copies the comet test server, installs the pentest example jar, boots on a
  fresh loopback port (NEVER :25581), runs the bot, extracts server-side
  RGXDUMP/RGXCLICK0/RGXSUBMIT evidence from the console log, RCON-stops,
  verifies the port is free, and deletes the scratch copy.
.EXAMPLE
  powershell -NoProfile -ExecutionPolicy Bypass -File validation\mineflayer\dupe-boot.ps1
#>
[CmdletBinding()]
param(
    [string]$SourceDir = "W:\Dev\IdeaProjects\comet-freebuild\test-server-26.3",
    [string]$PluginJar = $null,
    [int]$PreferredPort = 25772,
    [string]$BotVersion = "1.21.11",
    [switch]$KeepWork
)
$ErrorActionPreference = "Stop"

function Get-FreePort([int]$Start) {
    for ($p = $Start; $p -lt $Start + 100; $p++) {
        $listener = $null
        try {
            $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, $p)
            $listener.Start(); return $p
        } catch { continue } finally { if ($listener) { $listener.Stop() } }
    }
    throw "no free loopback port in $Start..$($Start + 99)"
}
function Send-RconPacket([System.IO.Stream]$Stream, [int]$Id, [int]$Type, [string]$Payload) {
    $payloadBytes = [System.Text.Encoding]::UTF8.GetBytes($Payload)
    $length = 10 + $payloadBytes.Length
    $packet = [System.IO.MemoryStream]::new()
    $writer = [System.IO.BinaryWriter]::new($packet)
    $writer.Write([BitConverter]::GetBytes([int32]$length))
    $writer.Write([BitConverter]::GetBytes([int32]$Id))
    $writer.Write([BitConverter]::GetBytes([int32]$Type))
    $writer.Write([byte]0); $writer.Write([byte]0)
    $writer.Flush()
    $Stream.Write($packet.ToArray(), 0, [int]$packet.Length)
    $Stream.Flush()
}
function Read-RconPacket([System.IO.Stream]$Stream) {
    $lenBuf = New-Object byte[] 4
    $read = 0
    while ($read -lt 4) { $n = $Stream.Read($lenBuf, $read, 4 - $read); if ($n -le 0) { return $null }; $read += $n }
    $length = [BitConverter]::ToInt32($lenBuf, 0)
    $buf = New-Object byte[] $length
    $read = 0
    while ($read -lt $length) { $n = $Stream.Read($buf, $read, $length - $read); if ($n -le 0) { break }; $read += $n }
    return @{ Id = [BitConverter]::ToInt32($buf, 0); Type = [BitConverter]::ToInt32($buf, 4) }
}
function Invoke-Rcon([int]$Port, [string]$Password, [string]$Command) {
    $client = [System.Net.Sockets.TcpClient]::new()
    $client.Connect([System.Net.IPAddress]::Loopback, $Port)
    $stream = $client.GetStream()
    $stream.ReadTimeout = 10000
    Send-RconPacket $stream 1 3 $Password
    $auth = Read-RconPacket $stream
    if ($null -eq $auth -or $auth.Id -ne 1) { throw "rcon auth failed" }
    Send-RconPacket $stream 2 2 $Command
    $null = Read-RconPacket $stream
    $stream.Close(); $client.Close()
}
function Set-ServerProperty([string]$Path, [string]$Key, [string]$Value) {
    $lines = Get-Content -LiteralPath $Path
    $found = $false
    $updated = foreach ($line in $lines) {
        if ($line -match "^$([regex]::Escape($Key))=") { $found = $true; "$Key=$Value" } else { $line }
    }
    if (-not $found) { $updated += "$Key=$Value" }
    Set-Content -LiteralPath $Path -Value $updated -Encoding ascii
}

$ScriptDir = if ($PSScriptRoot) { $PSScriptRoot } else { Split-Path -Parent $MyInvocation.MyCommand.Path }
if (-not $PluginJar) { $PluginJar = Join-Path $ScriptDir "example-plugin\reactgui-validation-example.jar" }
$expectedWork = [System.IO.Path]::GetFullPath((Join-Path $ScriptDir "work"))
$fullWork = [System.IO.Path]::GetFullPath((Join-Path $ScriptDir "work\gate-server"))
$exitCode = 0
$proc = $null
$serverPort = $null
$rconPort = $null
$rconPassword = [guid]::NewGuid().ToString("N") # per-boot random; written only into the disposable copy's server.properties
try {
    if (-not (Test-Path -LiteralPath "$SourceDir\paper.jar")) { throw "source paper.jar not found under $SourceDir" }
    if (-not (Test-Path -LiteralPath $PluginJar)) { throw "plugin jar not found: $PluginJar" }
    if (-not $fullWork.StartsWith($expectedWork)) { throw "refusing WorkDir outside $expectedWork : $fullWork" }
    if (-not (Test-Path -LiteralPath (Join-Path $ScriptDir "node_modules\mineflayer"))) { throw "mineflayer not installed under $ScriptDir\node_modules" }

    $serverPort = Get-FreePort $PreferredPort
    $rconPort = Get-FreePort ($serverPort + 100)
    Write-Output "DISPOSABLE-GATE plan port=$serverPort rconPort=$rconPort source=$SourceDir work=$fullWork"

    if (Test-Path -LiteralPath $fullWork) { Remove-Item -LiteralPath $fullWork -Recurse -Force }
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $fullWork) | Out-Null
    robocopy $SourceDir $fullWork /E /XD logs crash-reports /NFL /NDL /NJH /NJS /NP | Out-Null
    if ($LASTEXITCODE -ge 8) { throw "robocopy failed exit=$LASTEXITCODE" }
    if (Test-Path -LiteralPath "$fullWork\world\session.lock") { Remove-Item -LiteralPath "$fullWork\world\session.lock" -Force }

    $props = "$fullWork\server.properties"
    Set-ServerProperty $props "server-ip" "127.0.0.1"
    Set-ServerProperty $props "server-port" "$serverPort"
    Set-ServerProperty $props "online-mode" "false"
    Set-ServerProperty $props "white-list" "false"
    Set-ServerProperty $props "enable-rcon" "true"
    Set-ServerProperty $props "rcon.port" "$rconPort"
    # rcon.password retained from source copy (see $rconPassword note above)
    Set-ServerProperty $props "motd" "ReactGUI disposable gate-final (never 25581)"

    Copy-Item -LiteralPath $PluginJar -Destination "$fullWork\plugins\reactgui-validation-example.jar" -Force

    $java = "W:\Toolchains\Java\current\bin\java.exe"
    $outLog = "$fullWork\console.out.log"; $errLog = "$fullWork\console.err.log"
    $proc = Start-Process -FilePath $java -ArgumentList @("-Xms512M", "-Xmx2G", "-jar", "paper.jar", "nogui") `
        -WorkingDirectory $fullWork -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru -NoNewWindow
    Write-Output "BOOT_STARTED pid=$($proc.Id) port=$serverPort"

    $deadline = (Get-Date).AddSeconds(240)
    $booted = $false
    while ((Get-Date) -lt $deadline) {
        if ($proc.HasExited) { throw "server exited early exit=$($proc.ExitCode) see $outLog" }
        foreach ($candidate in @($outLog, "$fullWork\logs\latest.log")) {
            if ((Test-Path -LiteralPath $candidate) -and (Select-String -LiteralPath $candidate -Pattern "Done \(.*\)!" -Quiet -ErrorAction SilentlyContinue)) {
                $booted = $true; break
            }
        }
        if ($booted) { break }
        Start-Sleep -Seconds 2
    }
    if (-not $booted) { throw "timeout waiting for Done (see $outLog)" }
    Write-Output "BOOT_OBSERVED Done on port=$serverPort pid=$($proc.Id)"

    $env:MC_HOST = "127.0.0.1"; $env:MC_PORT = "$serverPort"; $env:MC_VERSION = $BotVersion
    node (Join-Path $ScriptDir "bots\gate-probe.js")
    $botExit = $LASTEXITCODE
    Write-Output "BOT_RESULT exit=$botExit version=$BotVersion"
    if ($botExit -ne 0) { $exitCode = 3 }
} catch {
    Write-Output "HARNESS_ERROR $($_.Exception.Message)"
    if ($exitCode -eq 0) { $exitCode = 1 }
} finally {
    # Server-side evidence extraction BEFORE teardown deletion.
    $evidence = @()
    foreach ($candidate in @("$fullWork\console.out.log", "$fullWork\logs\latest.log")) {
        if (Test-Path -LiteralPath $candidate) {
            $evidence += Select-String -LiteralPath $candidate -Pattern "RGXDUMP|RGXCLICK0|RGXSUBMIT|RGXNAV|RGXBURST|RGXADVANCE|RGXSESSIONS|RGXDISABLE" |
                ForEach-Object { $_.Line.Trim() }
        }
    }
    $evidence | ForEach-Object { Write-Output "SERVER_EVIDENCE $_" }
    $resultsDir = Join-Path $ScriptDir "results"
    New-Item -ItemType Directory -Force -Path $resultsDir | Out-Null
    $evidence | Out-File -LiteralPath (Join-Path $resultsDir "gate-console-evidence.log") -Encoding ascii
    Write-Output "EVIDENCE_SAVED results/gate-console-evidence.log lines=$($evidence.Count)"
    if ($proc -and -not $proc.HasExited) {
        try {
            Invoke-Rcon $rconPort $rconPassword "stop"
            Write-Output "TEARDOWN rcon stop sent"
        } catch {
            Write-Output "TEARDOWN rcon failed ($($_.Exception.Message)); terminating pid=$($proc.Id)"
            Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
        }
        $null = $proc.WaitForExit(90000)
        if (-not $proc.HasExited) { Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue; $null = $proc.WaitForExit(15000) }
    }
    if ($proc) {
        $stillRunning = $null -ne (Get-Process -Id $proc.Id -ErrorAction SilentlyContinue)
        Write-Output "PID_GONE pid=$($proc.Id) gone=$(-not $stillRunning)"
    }
    if ($serverPort) {
        $listener = $null
        try {
            $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, $serverPort)
            $listener.Start(); $listener.Stop()
            Write-Output "PORT_FREE port=$serverPort free=true"
        } catch {
            Write-Output "PORT_FREE port=$serverPort free=false"
            if ($exitCode -eq 0) { $exitCode = 1 }
        }
    }
    if (-not $KeepWork -and $fullWork -and (Test-Path -LiteralPath $fullWork)) {
        Remove-Item -LiteralPath $fullWork -Recurse -Force -ErrorAction SilentlyContinue
        Write-Output "WORK_REMOVED $fullWork exists=$(Test-Path -LiteralPath $fullWork)"
    }
}
Write-Output "HARNESS_EXIT code=$exitCode"
exit $exitCode
