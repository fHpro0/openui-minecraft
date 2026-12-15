# Contact sheet of screenshots: pwsh dev/sheet.ps1 <out.png> <columns> <crop x,y,w,h or -> <in1.png> <in2.png> ...
param([string]$out, [int]$cols, [string]$crop, [Parameter(ValueFromRemainingArguments = $true)][string[]]$files)
Add-Type -AssemblyName System.Drawing
$imgs = $files | ForEach-Object { [System.Drawing.Image]::FromFile((Resolve-Path $_)) }
if ($crop -ne "-") { $c = $crop.Split(",") | ForEach-Object { [int]$_ } } else { $c = 0, 0, $imgs[0].Width, $imgs[0].Height }
$rows = [Math]::Ceiling($imgs.Count / $cols)
$bmp = New-Object System.Drawing.Bitmap ($c[2] * $cols), ($c[3] * $rows)
$g = [System.Drawing.Graphics]::FromImage($bmp)
for ($i = 0; $i -lt $imgs.Count; $i++) {
  $dst = New-Object System.Drawing.Rectangle (($i % $cols) * $c[2]), ([Math]::Floor($i / $cols) * $c[3]), $c[2], $c[3]
  $src = New-Object System.Drawing.Rectangle $c[0], $c[1], $c[2], $c[3]
  $g.DrawImage($imgs[$i], $dst, $src, [System.Drawing.GraphicsUnit]::Pixel)
}
$bmp.Save($out, [System.Drawing.Imaging.ImageFormat]::Png)
$imgs | ForEach-Object { $_.Dispose() }
"saved $out"
