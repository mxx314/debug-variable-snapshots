$ErrorActionPreference = 'Stop'

$goRoot = 'C:\Go'
$goBin = Join-Path $goRoot 'bin'
$outDir = 'C:\ai\.tmp'
$outFile = Join-Path $outDir 'set-go-machine-env.out'

New-Item -ItemType Directory -Force -Path $outDir | Out-Null

if (!(Test-Path (Join-Path $goBin 'go.exe'))) {
    throw "go.exe was not found under $goBin"
}

[Environment]::SetEnvironmentVariable('GOROOT', $goRoot, 'Machine')
[Environment]::SetEnvironmentVariable('GOARCH', $null, 'Machine')
[Environment]::SetEnvironmentVariable('GOOS', $null, 'Machine')

$machinePath = [Environment]::GetEnvironmentVariable('Path', 'Machine')
$goBinNormalized = $goBin.TrimEnd('\')
$oldX86Go = 'C:\Program Files (x86)\Go\bin'
$oldProgramFilesGo = 'C:\Program Files\Go\bin'

$pathParts = @($machinePath -split ';' | Where-Object {
    $part = $_.Trim()
    if (-not $part) {
        return $false
    }

    $normalized = $part.TrimEnd('\')
    return $normalized -ine $goBinNormalized `
        -and $normalized -ine $oldX86Go `
        -and $normalized -ine $oldProgramFilesGo
})

[Environment]::SetEnvironmentVariable('Path', (@($goBin) + $pathParts -join ';'), 'Machine')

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
"machine env updated" | Add-Content -Path $outFile -Encoding UTF8
