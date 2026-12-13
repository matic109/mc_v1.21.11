$ErrorActionPreference = 'Stop'
$path = Join-Path $PSScriptRoot 'verify-final.ps1'
$tokens = $null
$errors = $null
$ast = [System.Management.Automation.Language.Parser]::ParseFile($path, [ref]$tokens, [ref]$errors)
if ($errors.Count) { throw ($errors | Out-String) }
$function = $ast.Find({ param($node)
    $node -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq 'Test-MatrixAcceptance'
}, $true)
if (-not $function) { throw 'Acceptance function missing' }
Invoke-Expression $function.Extent.Text
$fields = @('complete','coverageComplete','functionalPass','anticheatNoFlagPass','positiveControlPass')
$accepted = @{}
foreach ($field in $fields) { $accepted[$field] = $true }
if (-not (Test-MatrixAcceptance $accepted)) { throw 'A fully accepted matrix must pass' }
foreach ($field in $fields) {
    $failed = $accepted.Clone()
    $failed[$field] = $false
    if (Test-MatrixAcceptance $failed) { throw ('Acceptance ignored failure: ' + $field) }
}
$tail = $ast.EndBlock.Statements[-1].Extent.Text
if ($tail -notmatch '-not \$result.accepted' -or $tail -notmatch 'exit 1') {
    throw 'Completed rejected verification must return nonzero'
}
Write-Output 'PASS: full acceptance and five independent rejection paths; final command rejects failed acceptance'
