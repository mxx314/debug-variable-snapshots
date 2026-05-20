$ErrorActionPreference = 'Stop'

$goRoot = 'C:\Users\admin\AppData\Local\Programs\Go\go1.24.9.windows-amd64'
$goBin = Join-Path $goRoot 'bin'
$outDir = 'C:\ai\.tmp'
$outFile = Join-Path $outDir 'set-go-user-root-machine-env.out'

New-Item -ItemType Directory -Force -Path $outDir | Out-Null

if (!(Test-Path (Join-Path $goBin 'go.exe'))) {
    throw "go.exe was not found under $goBin"
}

function Normalize-PathPart([string] $value) {
    return $value.Trim().TrimEnd('\')
}

function Clean-Path([string] $pathValue) {
    $goBinNormalized = Normalize-PathPart $goBin
    $blocked = @(
        'C:\Go\bin',
        'C:\Program Files (x86)\Go\bin',
        'C:\Program Files\Go\bin'
    ) | ForEach-Object { Normalize-PathPart $_ }

    $parts = @($pathValue -split ';' | Where-Object {
        $part = $_.Trim()
        if (-not $part) {
            return $false
        }

        $normalized = Normalize-PathPart $part
        return $normalized -ine $goBinNormalized -and -not ($blocked -icontains $normalized)
    })

    return (@($goBin) + $parts -join ';')
}

[Environment]::SetEnvironmentVariable('GOROOT', $goRoot, 'Machine')
[Environment]::SetEnvironmentVariable('GOARCH', $null, 'Machine')
[Environment]::SetEnvironmentVariable('GOOS', $null, 'Machine')
[Environment]::SetEnvironmentVariable('Path', (Clean-Path ([Environment]::GetEnvironmentVariable('Path', 'Machine'))), 'Machine')

Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public class EnvBroadcast {
  [DllImport("user32.dll", SetLastError=true, CharSet=CharSet.Auto)]
  public static extern IntPtr SendMessageTimeout(IntPtr hWnd, uint Msg, UIntPtr wParam, string lParam, uint fuFlags, uint uTimeout, out UIntPtr lpdwResult);
}
'@

$result = [UIntPtr]::Zero
[EnvBroadcast]::SendMessageTimeout([IntPtr]0xffff, 0x1A, [UIntPtr]::Zero, 'Environment', 2, 5000, [ref]$result) | Out-Null

& (Join-Path $goBin 'go.exe') version | Set-Content -Path $outFile -Encoding UTF8
& (Join-Path $goBin 'go.exe') env GOOS GOARCH GOHOSTOS GOHOSTARCH GOROOT | Add-Content -Path $outFile -Encoding UTF8
"machine env updated: $goRoot" | Add-Content -Path $outFile -Encoding UTF8
