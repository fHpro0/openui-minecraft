# Test helper for the dev client window (Windows only).
#   pwsh dev/win.ps1 shot <out.png>           capture the Minecraft window
#   pwsh dev/win.ps1 click <x> <y>            left-click at window-relative client coords
#   pwsh dev/win.ps1 rightclick                right-click at the crosshair
#   pwsh dev/win.ps1 hold <ms> [right]         hold a mouse button at the crosshair (mine, eat, use)
#   pwsh dev/win.ps1 wheel up|down [n]         n mouse-wheel notches (in game: hotbar scroll)
#   Note: the 26.x client runs on SDL3, which reads the mouse (buttons and wheel) from raw input while
#   it is grabbed in game, so posted click/rightclick/hold/wheel do not reach the world (they do reach
#   menus such as chat or inventory). Keys (T, ENTER, ESC, 1-9, F, ...) and typed text do.
#   pwsh dev/win.ps1 type "<text>"            type text into the focused window
#   pwsh dev/win.ps1 key <ENTER|ESC|TAB|T|..> press one key (a posted Shift is dropped by SDL: no sneak)
#   pwsh dev/win.ps1 info                     print window client rect
#   OUI_CLIENT=<name> picks the client started with dev/client.mjs --name <name> (several at once)
#   rclick <x> <y> / rrclick / rtype: real input, only while Minecraft is the foreground window
param([string]$cmd, [string]$a, [string]$b)

Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.Windows.Forms
Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class W {
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }
  [StructLayout(LayoutKind.Sequential)] public struct POINT { public int X, Y; }
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr hdc, uint flags);
  [DllImport("user32.dll")] public static extern bool GetClientRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern bool ClientToScreen(IntPtr h, ref POINT p);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int c);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, uint x, uint y, uint d, UIntPtr e);
  [DllImport("user32.dll")] public static extern void keybd_event(byte vk, byte scan, uint f, UIntPtr e);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern void SwitchToThisWindow(IntPtr h, bool alt);
  [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h, uint msg, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] public static extern uint MapVirtualKey(uint code, uint type);
}
"@

[W]::SetProcessDPIAware() | Out-Null
$procs = Get-Process javaw, java -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowTitle -like "Minecraft*" }
# With several test clients, OUI_CLIENT=<player name> picks the one started with --name <player name>.
if ($env:OUI_CLIENT) {
  $ids = (Get-CimInstance Win32_Process -Filter "Name='java.exe' or Name='javaw.exe'" | Where-Object { $_.CommandLine -match "--username $($env:OUI_CLIENT)( |$)" }).ProcessId
  $procs = $procs | Where-Object { $ids -contains $_.Id }
}
$proc = $procs | Select-Object -First 1
if (-not $proc) { Write-Error "Minecraft window not found"; exit 1 }
$h = $proc.MainWindowHandle

function Focus {
  if ([W]::GetForegroundWindow() -ne $h) {
    [W]::ShowWindow($h, 9) | Out-Null
    [W]::keybd_event(0x12, 0, 0, [UIntPtr]::Zero); [W]::keybd_event(0x12, 0, 2, [UIntPtr]::Zero)  # ALT tap unlocks SetForegroundWindow
    [W]::SetForegroundWindow($h) | Out-Null
    [W]::SwitchToThisWindow($h, $true)
    Start-Sleep -Milliseconds 300
  }
}
function Origin { $p = New-Object W+POINT; [W]::ClientToScreen($h, [ref]$p) | Out-Null; $p }
function Size { $r = New-Object W+RECT; [W]::GetClientRect($h, [ref]$r) | Out-Null; $r }

switch ($cmd) {
  "info" { $o = Origin; $s = Size; "origin=$($o.X),$($o.Y) size=$($s.R)x$($s.B)" }
  "shot" {
    # PrintWindow with PW_CLIENTONLY|PW_RENDERFULLCONTENT reads the window itself, even when covered.
    $s = Size
    $bmp = New-Object System.Drawing.Bitmap $s.R, $s.B
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $hdc = $g.GetHdc()
    $ok = [W]::PrintWindow($h, $hdc, 3)
    $g.ReleaseHdc($hdc)
    $bmp.Save($a, [System.Drawing.Imaging.ImageFormat]::Png)
    "saved $a ($($s.R)x$($s.B)) printwindow=$ok"
  }
  # Input goes to the window as messages: no focus change, the real mouse and keyboard stay untouched.
  "click" {
    [W]::PostMessage($h, 0x7, [IntPtr]0, [IntPtr]0) | Out-Null    # WM_SETFOCUS: GLFW marks the window active
    Start-Sleep -Milliseconds 30
    $l = [IntPtr](([int]$b -shl 16) -bor ([int]$a -band 0xFFFF))
    [W]::PostMessage($h, 0x200, [IntPtr]0, $l) | Out-Null   # WM_MOUSEMOVE
    Start-Sleep -Milliseconds 80
    [W]::PostMessage($h, 0x201, [IntPtr]1, $l) | Out-Null   # WM_LBUTTONDOWN
    Start-Sleep -Milliseconds 50
    [W]::PostMessage($h, 0x202, [IntPtr]0, $l) | Out-Null   # WM_LBUTTONUP
    Start-Sleep -Milliseconds 150
    "clicked $a,$b"
  }
  # Right click at the crosshair (window messages, like click): use items, talk to NPCs.
  "rightclick" {
    [W]::PostMessage($h, 0x7, [IntPtr]0, [IntPtr]0) | Out-Null
    Start-Sleep -Milliseconds 30
    $l = [IntPtr](([int]360 -shl 16) -bor (640 -band 0xFFFF))
    [W]::PostMessage($h, 0x204, [IntPtr]2, $l) | Out-Null   # WM_RBUTTONDOWN
    Start-Sleep -Milliseconds 60
    [W]::PostMessage($h, 0x205, [IntPtr]0, $l) | Out-Null   # WM_RBUTTONUP
    Start-Sleep -Milliseconds 150
    "right-clicked"
  }
  # Hold the left (or right) button at the crosshair: breaking blocks, eating.
  "hold" {
    [W]::PostMessage($h, 0x7, [IntPtr]0, [IntPtr]0) | Out-Null
    Start-Sleep -Milliseconds 30
    $l = [IntPtr](([int]360 -shl 16) -bor (640 -band 0xFFFF))
    $down, $up, $wp = if ($b -eq "right") { 0x204, 0x205, 2 } else { 0x201, 0x202, 1 }
    [W]::PostMessage($h, $down, [IntPtr]$wp, $l) | Out-Null
    Start-Sleep -Milliseconds ([int]$a)
    [W]::PostMessage($h, $up, [IntPtr]0, $l) | Out-Null
    Start-Sleep -Milliseconds 100
    "held $a ms"
  }
  # Mouse wheel notches (window messages): positive = up/away, negative = down. Scrolls the hotbar in game.
  "wheel" {
    [W]::PostMessage($h, 0x7, [IntPtr]0, [IntPtr]0) | Out-Null
    $o = Origin
    $l = [IntPtr]((($o.Y + 360) -shl 16) -bor (($o.X + 640) -band 0xFFFF))
    $n = if ($b) { [int]$b } else { 1 }; $d = if ($a -eq "down") { -120 } else { 120 }
    for ($i = 0; $i -lt $n; $i++) {
      [W]::PostMessage($h, 0x20A, [IntPtr](($d -band 0xFFFF) -shl 16), $l) | Out-Null   # WM_MOUSEWHEEL
      Start-Sleep -Milliseconds 120
    }
    "wheel $a $n"
  }
  "type" {
    foreach ($ch in $a.ToCharArray()) { [W]::PostMessage($h, 0x102, [IntPtr][int]$ch, [IntPtr]1) | Out-Null; Start-Sleep -Milliseconds 15 }  # WM_CHAR
    "typed"
  }
  "key" {
    $vk = @{ ENTER = 0x0D; ESC = 0x1B; TAB = 0x09; BACKSPACE = 0x08; UP = 0x26; DOWN = 0x28; LEFT = 0x25; RIGHT = 0x27; T = 0x54; SLASH = 0xBF }[$a]
    if (-not $vk) { $vk = [int][char]$a.ToUpper() }
    $sc = [W]::MapVirtualKey($vk, 0)
    [W]::PostMessage($h, 0x100, [IntPtr]$vk, [IntPtr](1 -bor ($sc -shl 16))) | Out-Null          # WM_KEYDOWN
    Start-Sleep -Milliseconds 40
    [W]::PostMessage($h, 0x101, [IntPtr]$vk, [IntPtr](1 -bor ($sc -shl 16) -bor 0xC0000000)) | Out-Null  # WM_KEYUP
    "key $a"
  }
  # Real input (needs focus). Guarded: nothing is sent unless Minecraft is the foreground window.
  "rclick" {
    Focus
    if ([W]::GetForegroundWindow() -ne $h) { Write-Error "Minecraft is not in the foreground; input not sent"; exit 2 }
    $o = Origin
    [W]::SetCursorPos($o.X + [int]$a, $o.Y + [int]$b) | Out-Null
    Start-Sleep -Milliseconds 120
    [W]::mouse_event(0x2, 0, 0, 0, [UIntPtr]::Zero); Start-Sleep -Milliseconds 60
    [W]::mouse_event(0x4, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 150
    "rclicked $a,$b"
  }
  "rrclick" {
    Focus
    if ([W]::GetForegroundWindow() -ne $h) { Write-Error "Minecraft is not in the foreground; input not sent"; exit 2 }
    $o = Origin
    [W]::SetCursorPos($o.X + 640, $o.Y + 360) | Out-Null
    Start-Sleep -Milliseconds 120
    [W]::mouse_event(0x8, 0, 0, 0, [UIntPtr]::Zero); Start-Sleep -Milliseconds 60
    [W]::mouse_event(0x10, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 150
    "real right-click"
  }
  "rtype" {
    Focus
    if ([W]::GetForegroundWindow() -ne $h) { Write-Error "Minecraft is not in the foreground; input not sent"; exit 2 }
    [System.Windows.Forms.SendKeys]::SendWait($a); "rtyped"
  }
  default { "usage: shot|click|type|key|info" }
}
