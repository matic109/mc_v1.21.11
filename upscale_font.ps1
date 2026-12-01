Add-Type -AssemblyName System.Drawing
$src = New-Object System.Drawing.Bitmap("assets/minecraft/textures/font/ascii.png")
$scale = 4
$dstW = $src.Width * $scale
$dstH = $src.Height * $scale
$dst = New-Object System.Drawing.Bitmap $dstW, $dstH, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb

for ($y = 0; $y -lt $src.Height; $y++) {
    for ($x = 0; $x -lt $src.Width; $x++) {
        $c = $src.GetPixel($x, $y)
        if ($c.A -gt 0) {
            # Fill 4x4 block
            for ($dy = 0; $dy -lt $scale; $dy++) {
                for ($dx = 0; $dx -lt $scale; $dx++) {
                    $dst.SetPixel($x * $scale + $dx, $y * $scale + $dy, $c)
                }
            }
        }
    }
}

# Corner smoothing: soften outer corner subpixels
for ($y = 0; $y -lt $src.Height; $y++) {
    $cellY = [math]::Floor($y / 8)
    for ($x = 0; $x -lt $src.Width; $x++) {
        $cellX = [math]::Floor($x / 8)
        $c = $src.GetPixel($x, $y)
        if ($c.A -gt 0) {
            # Check 4 neighbors
            $up = if ($y -gt 0 -and [math]::Floor(($y-1)/8) -eq $cellY) { $src.GetPixel($x, $y-1).A -gt 0 } else { $false }
            $down = if ($y -lt 127 -and [math]::Floor(($y+1)/8) -eq $cellY) { $src.GetPixel($x, $y+1).A -gt 0 } else { $false }
            $left = if ($x -gt 0 -and [math]::Floor(($x-1)/8) -eq $cellX) { $src.GetPixel($x-1, $y).A -gt 0 } else { $false }
            $right = if ($x -lt 127 -and [math]::Floor(($x+1)/8) -eq $cellX) { $src.GetPixel($x+1, $y).A -gt 0 } else { $false }
            
            # Diagonal neighbors
            $diagUL = if ($up -and $left) { $src.GetPixel($x-1, $y-1).A -gt 0 } else { $false }
            $diagUR = if ($up -and $right) { $src.GetPixel($x+1, $y-1).A -gt 0 } else { $false }
            $diagDL = if ($down -and $left) { $src.GetPixel($x-1, $y+1).A -gt 0 } else { $false }
            $diagDR = if ($down -and $right) { $src.GetPixel($x+1, $y+1).A -gt 0 } else { $false }

            $bx = $x * $scale
            $by = $y * $scale

            # Outer top-left corner
            if (-not $up -and -not $left) {
                $dst.SetPixel($bx, $by, [System.Drawing.Color]::FromArgb(60, 255, 255, 255))
                $dst.SetPixel($bx + 1, $by, [System.Drawing.Color]::FromArgb(180, 255, 255, 255))
                $dst.SetPixel($bx, $by + 1, [System.Drawing.Color]::FromArgb(180, 255, 255, 255))
            }
            # Outer top-right corner
            if (-not $up -and -not $right) {
                $dst.SetPixel($bx + 3, $by, [System.Drawing.Color]::FromArgb(60, 255, 255, 255))
                $dst.SetPixel($bx + 2, $by, [System.Drawing.Color]::FromArgb(180, 255, 255, 255))
                $dst.SetPixel($bx + 3, $by + 1, [System.Drawing.Color]::FromArgb(180, 255, 255, 255))
            }
            # Outer bottom-left corner
            if (-not $down -and -not $left) {
                $dst.SetPixel($bx, $by + 3, [System.Drawing.Color]::FromArgb(60, 255, 255, 255))
                $dst.SetPixel($bx + 1, $by + 3, [System.Drawing.Color]::FromArgb(180, 255, 255, 255))
                $dst.SetPixel($bx, $by + 2, [System.Drawing.Color]::FromArgb(180, 255, 255, 255))
            }
            # Outer bottom-right corner
            if (-not $down -and -not $right) {
                $dst.SetPixel($bx + 3, $by + 3, [System.Drawing.Color]::FromArgb(60, 255, 255, 255))
                $dst.SetPixel($bx + 2, $by + 3, [System.Drawing.Color]::FromArgb(180, 255, 255, 255))
                $dst.SetPixel($bx + 3, $by + 2, [System.Drawing.Color]::FromArgb(180, 255, 255, 255))
            }
        }
    }
}

$dst.Save("src/main/resources/assets/minecraft/textures/font/ascii.png", [System.Drawing.Imaging.ImageFormat]::Png)
$src.Dispose()
$dst.Dispose()
