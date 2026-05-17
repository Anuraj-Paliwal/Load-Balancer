# ========================================
# Simple CLI Client for Load Balancer
# ========================================

$API_URL = "http://localhost:9090/api"

function Test-LoadBalancer {
    try {
        Invoke-RestMethod -Uri "$API_URL/health" -Method Get -TimeoutSec 2 | Out-Null
        return $true
    } catch {
        return $false
    }
}

function Invoke-Query {
    param([string]$sql)

    if ([string]::IsNullOrWhiteSpace($sql)) {
        Write-Host "Empty query. Please enter a valid SQL command."
        return
    }

    try {
        $body = @{ sql = $sql } | ConvertTo-Json
        $result = Invoke-RestMethod -Uri "$API_URL/query" -Method Post -ContentType "application/json" -Body $body

        if ($result.success) {
            Write-Host "`nQuery SUCCESS on server $($result.serverName)"
            Write-Host "Execution time: $($result.executionTimeMs) ms"
            Write-Host "Rows returned: $($result.rowCount)"
        } else {
            Write-Host "`nQuery FAILED: $($result.errorMessage)"
        }

        if ($result.data -and $result.data.Count -gt 0) {
            Write-Host "`nData Preview (first 10 rows):"
            $result.data | Select-Object -First 10 | Format-Table -AutoSize
        }

    } catch {
        Write-Host "Failed to execute query. Error: $($_.Exception.Message)"
    }
}

function Show-Help {
    Write-Host "`nAvailable Commands:"
    Write-Host "  SQL statements like: SELECT * FROM film LIMIT 5;"
    Write-Host "  help     - Show this help menu"
    Write-Host "  clear    - Clear screen"
    Write-Host "  stats    - Show server statistics"
    Write-Host "  exit     - Exit application"
}

function Show-Statistics {
    Write-Host "`nLoad Balancer Statistics"
    Write-Host "  Strategy: Round Robin"
    Write-Host "  Active Servers: 3 (Server-1, Server-2, Server-3)"
    Write-Host "  Queries Executed: Check server logs"
}

function Start-CLI {
    Write-Host "Simple CLI for Game Theory Load Balancer"

    if (-not (Test-LoadBalancer)) {
        Write-Host "Load balancer is not running. Please start it first."
        return
    }

    Show-Help

    while ($true) {
        $input = Read-Host "`nSQL>"

        switch ($input.Trim().ToLower()) {
            "exit" { Write-Host "Goodbye!"; return }
            "help" { Show-Help }
            "clear" { Clear-Host; Show-Help }
            "stats" { Show-Statistics }
            "" { } # do nothing
            default { Invoke-Query -sql $input }
        }
    }
}

# Start the CLI
Start-CLI
