#!/usr/bin/env bash

set -u

HOST="http://172.20.192.1:9090"
ENDPOINT="$HOST/api/query"

WORKERS=${1:-500}
REQUESTS_PER_WORKER=${2:-600}

TOTAL_REQUESTS=$((WORKERS * REQUESTS_PER_WORKER))

TIMESTAMP=$(date +%Y%m%d_%H%M%S)

RESULTS_DIR="results_$TIMESTAMP"
mkdir -p "$RESULTS_DIR"

RESULTS_CSV="$RESULTS_DIR/results.csv"
SUMMARY_FILE="$RESULTS_DIR/summary.txt"

# ============================================================
# QUERIES
# ============================================================

QUERIES=(
"SELECT * FROM film WHERE film_id = 1;"
"SELECT title, rental_rate FROM film LIMIT 10;"
"SELECT first_name, last_name FROM actor WHERE actor_id < 10;"
"SELECT name FROM category;"
"SELECT f.title, c.name FROM film f JOIN film_category fc ON f.film_id = fc.film_id JOIN category c ON fc.category_id = c.category_id LIMIT 20;"
"SELECT cu.first_name, cu.last_name, a.address FROM customer cu JOIN address a ON cu.address_id = a.address_id LIMIT 20;"
"SELECT r.rental_id, f.title FROM rental r JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id LIMIT 20;"
"SELECT category_id, COUNT(*) FROM film_category GROUP BY category_id;"
"SELECT customer_id, COUNT(*) FROM rental GROUP BY customer_id ORDER BY COUNT(*) DESC LIMIT 20;"
"SELECT film_id, AVG(rental_rate) FROM film GROUP BY film_id;"
"SELECT COUNT(*) FROM film f1 JOIN film f2 ON f1.length = f2.length;"
"SELECT COUNT(*) FROM actor a1 JOIN actor a2 ON a1.last_name = a2.last_name;"
"SELECT COUNT(*) FROM rental r1 JOIN rental r2 ON r1.rental_date = r2.rental_date;"
"SELECT * FROM film ORDER BY random() LIMIT 50;"
"SELECT * FROM rental ORDER BY rental_date DESC;"
"SELECT * FROM payment ORDER BY amount DESC;"
"SELECT COUNT(*) FROM film f JOIN inventory i ON f.film_id = i.film_id JOIN rental r ON i.inventory_id = r.inventory_id JOIN payment p ON r.rental_id = p.rental_id;"
"SELECT c.name, COUNT(*) FROM category c JOIN film_category fc ON c.category_id = fc.category_id JOIN film f ON fc.film_id = f.film_id JOIN inventory i ON f.film_id = i.film_id JOIN rental r ON i.inventory_id = r.inventory_id GROUP BY c.name;"
"BEGIN; SELECT * FROM film WHERE film_id = 1 FOR UPDATE; COMMIT;"
"BEGIN; SELECT * FROM customer WHERE customer_id = 1 FOR UPDATE; COMMIT;"
"BEGIN; SELECT * FROM inventory WHERE inventory_id = 1 FOR UPDATE; COMMIT;"
"BEGIN; UPDATE rental SET return_date = NOW() WHERE rental_id IN (SELECT rental_id FROM rental ORDER BY rental_date DESC LIMIT 10); COMMIT;"
"BEGIN; UPDATE payment SET amount = LEAST(amount * 1.01, 999.99) WHERE payment_id IN (SELECT payment_id FROM payment ORDER BY payment_date DESC LIMIT 10); COMMIT;"
)

QUERY_COUNT=${#QUERIES[@]}

# ============================================================
# CSV HEADER
# ============================================================

echo "rt,server,success,error,query_type" > "$RESULTS_CSV"

# ============================================================
# QUERY CLASSIFIER
# ============================================================

classify_query() {
    local sql="${1^^}"

    if [[ "$sql" == *"JOIN"*"JOIN"*"JOIN"*"JOIN"* ]]; then
        echo "4-WAY JOIN"
    elif [[ "$sql" == *"JOIN"*"JOIN"*"JOIN"* ]]; then
        echo "3-WAY JOIN"
    elif [[ "$sql" == *"JOIN"*"JOIN"* ]]; then
        echo "2-WAY JOIN"
    elif [[ "$sql" == *"JOIN"* ]]; then
        echo "JOIN"
    elif [[ "$sql" == *"BEGIN"* ]]; then
        echo "TRANSACTION"
    elif [[ "$sql" == *"GROUP BY"* || "$sql" == *"ORDER BY"* ]]; then
        echo "AGGREGATE"
    else
        echo "SELECT"
    fi
}

# ============================================================
# WORKER
# ============================================================

worker() {

    local wid=$1
    local outfile="$RESULTS_DIR/worker_$wid.csv"

    for ((i=0;i<REQUESTS_PER_WORKER;i++)); do

        local qidx=$(( RANDOM % QUERY_COUNT ))
        local sql="${QUERIES[$qidx]}"

        local qtype
        qtype=$(classify_query "$sql")

        local payload
        payload="{\"sql\":\"${sql//\"/\\\"}\"}"

        # SINGLE CURL PROCESS
        # NO TEMP FILES
        # NO BC
        # NO LOCKING

        local response
        response=$(curl -s \
            --http1.1 \
            --keepalive-time 30 \
            --max-time 60 \
            -H "Content-Type: application/json" \
            -X POST "$ENDPOINT" \
            -d "$payload" \
            -w '|||%{http_code}|%{time_total}' )

        local body="${response%|||*}"
        local metrics="${response##*|||}"

        IFS='|' read -r http_code time_total <<< "$metrics"

        local rt_ms
        rt_ms=$(awk "BEGIN {print int($time_total * 1000)}")

        local success="true"
        local error=""
        local server="unknown"

        if [[ "$http_code" != "200" ]]; then
            success="false"
            error="HTTP_$http_code"
        fi

        if [[ "$body" =~ \"serverName\":\"([^\"]+)\" ]]; then
            server="${BASH_REMATCH[1]}"
        fi

        if [[ "$body" =~ \"success\":false ]]; then
            success="false"

            if [[ "$body" =~ \"errorMessage\":\"([^\"]+)\" ]]; then
                error="${BASH_REMATCH[1]}"
            else
                error="QUERY_FAILED"
            fi
        fi

        echo "$rt_ms,$server,$success,$error,$qtype" >> "$outfile"

    done
}

# ============================================================
# HEALTH CHECK
# ============================================================

echo "====================================================="
echo " Ultra-Fast Stackelberg Load Tester"
echo "====================================================="
echo " Target       : $ENDPOINT"
echo " Workers      : $WORKERS"
echo " Req/Worker   : $REQUESTS_PER_WORKER"
echo " Total Req    : $TOTAL_REQUESTS"
echo "====================================================="

HEALTH=$(curl -s -o /dev/null -w "%{http_code}" "$HOST/api/health")

if [[ "$HEALTH" != "200" ]]; then
    echo "Server health failed."
    exit 1
fi

# ============================================================
# RUN TEST
# ============================================================

START=$(date +%s)

echo ""
echo "Launching workers..."

for ((w=1;w<=WORKERS;w++)); do
    worker "$w" &
done

wait

END=$(date +%s)

DURATION=$((END - START))

echo ""
echo "Merging CSV files..."

cat "$RESULTS_DIR"/worker_*.csv >> "$RESULTS_CSV"

# ============================================================
# RESPONSE TIMES
# ============================================================

mapfile -t TIMES < <(
    awk -F',' 'NR>1 {print $1}' "$RESULTS_CSV" | sort -n
)

COUNT=${#TIMES[@]}

SUM=0
for t in "${TIMES[@]}"; do
    ((SUM += t))
done

AVG=$((SUM / COUNT))

MIN=${TIMES[0]}
MAX=${TIMES[$((COUNT-1))]}

P50=${TIMES[$((COUNT*50/100))]}
P90=${TIMES[$((COUNT*90/100))]}
P95=${TIMES[$((COUNT*95/100))]}
P99=${TIMES[$((COUNT*99/100))]}

# ============================================================
# SERVER DISTRIBUTION
# ============================================================

SERVER_STATS=$(awk -F',' '
NR>1 {
    total[$2]++
    if($3=="true") ok[$2]++
    else err[$2]++
}
END {
    for(s in total)
        printf "  %-18s : %d req  (ok: %d  err: %d)\n",
        s,total[s],ok[s]+0,err[s]+0
}' "$RESULTS_CSV")

# ============================================================
# QUERY TYPE STATS
# ============================================================

QUERY_STATS=$(awk -F',' '
NR>1 {
    q[$5]++
    rt[$5]+=$1
}
END {
    for(i in q)
        printf "  %-16s : %d req  avg %dms\n",
        i,q[i],rt[i]/q[i]
}' "$RESULTS_CSV")

# ============================================================
# ERRORS
# ============================================================

ERRORS=$(awk -F',' '
NR>1 && $4 != "" {
    err[$4]++
}
END {
    for(e in err)
        printf "  %-32s : %d\n", e, err[e]
}' "$RESULTS_CSV")

# ============================================================
# SUCCESS/FAIL
# ============================================================

SUCCESS=$(awk -F',' 'NR>1 && $3=="true" {c++} END {print c+0}' "$RESULTS_CSV")
FAIL=$(awk -F',' 'NR>1 && $3=="false" {c++} END {print c+0}' "$RESULTS_CSV")

THROUGHPUT=$((COUNT / DURATION))

# ============================================================
# SUMMARY
# ============================================================

{
echo ""
echo "================================================"
echo "  LOAD TEST SUMMARY"
echo "================================================"
echo ""
echo "  Duration          : ${DURATION}s"
echo "  Total Requests    : $COUNT"
echo "  Successful        : $SUCCESS"
echo "  Failed            : $FAIL"
echo "  Throughput        : ${THROUGHPUT} req/s"
echo ""

echo "  -- Response Times ----------------------------"
printf "  Min               : %sms\n" "$MIN"
printf "  Avg               : %sms\n" "$AVG"
printf "  P50 (median)      : %sms\n" "$P50"
printf "  P90               : %sms\n" "$P90"
printf "  P95               : %sms\n" "$P95"
printf "  P99               : %sms\n" "$P99"
printf "  Max               : %sms\n" "$MAX"

echo ""
echo "  -- Per-Server Distribution -------------------"
echo "$SERVER_STATS"

echo ""
echo "  -- Per Query Type ----------------------------"
echo "$QUERY_STATS"

echo ""
echo "  -- Error Breakdown ---------------------------"

if [[ -z "$ERRORS" ]]; then
    echo "  (no errors)"
else
    echo "$ERRORS"
fi

echo ""
echo "================================================"
echo " CSV: $RESULTS_CSV"
echo "================================================"

} | tee "$SUMMARY_FILE"















































#(NEW ONE)

# #!/usr/bin/env bash
# set -u

# HOST="http://172.20.192.1:9090"
# ENDPOINT="$HOST/api/query"

# TOTAL_REQUESTS=${1:-10000}
# CONCURRENCY=${2:-20}       # concurrent workers — 20 is plenty for a local i7

# TIMESTAMP=$(date +%Y%m%d_%H%M%S)
# RESULTS_DIR="results_$TIMESTAMP"
# mkdir -p "$RESULTS_DIR"
# RESULTS_CSV="$RESULTS_DIR/results.csv"
# SUMMARY_FILE="$RESULTS_DIR/summary.txt"

# # ============================================================
# # QUERIES
# # ============================================================

# QUERIES=(
# "SELECT * FROM film WHERE film_id = 1;"
# "SELECT title, rental_rate FROM film LIMIT 10;"
# "SELECT first_name, last_name FROM actor WHERE actor_id < 10;"
# "SELECT name FROM category;"
# "SELECT f.title, c.name FROM film f JOIN film_category fc ON f.film_id = fc.film_id JOIN category c ON fc.category_id = c.category_id LIMIT 20;"
# "SELECT cu.first_name, cu.last_name, a.address FROM customer cu JOIN address a ON cu.address_id = a.address_id LIMIT 20;"
# "SELECT r.rental_id, f.title FROM rental r JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id LIMIT 20;"
# "SELECT category_id, COUNT(*) FROM film_category GROUP BY category_id;"
# "SELECT customer_id, COUNT(*) FROM rental GROUP BY customer_id ORDER BY COUNT(*) DESC LIMIT 20;"
# "SELECT film_id, AVG(rental_rate) FROM film GROUP BY film_id;"
# "SELECT COUNT(*) FROM film f1 JOIN film f2 ON f1.length = f2.length;"
# "SELECT COUNT(*) FROM actor a1 JOIN actor a2 ON a1.last_name = a2.last_name;"
# "SELECT COUNT(*) FROM rental r1 JOIN rental r2 ON r1.rental_date = r2.rental_date;"
# "SELECT * FROM film ORDER BY random() LIMIT 50;"
# "SELECT * FROM rental ORDER BY rental_date DESC;"
# "SELECT * FROM payment ORDER BY amount DESC;"
# "SELECT COUNT(*) FROM film f JOIN inventory i ON f.film_id = i.film_id JOIN rental r ON i.inventory_id = r.inventory_id JOIN payment p ON r.rental_id = p.rental_id;"
# "SELECT c.name, COUNT(*) FROM category c JOIN film_category fc ON c.category_id = fc.category_id JOIN film f ON fc.film_id = f.film_id JOIN inventory i ON f.film_id = i.film_id JOIN rental r ON i.inventory_id = r.inventory_id GROUP BY c.name;"
# "BEGIN; SELECT * FROM film WHERE film_id = 1 FOR UPDATE; COMMIT;"
# "BEGIN; SELECT * FROM customer WHERE customer_id = 1 FOR UPDATE; COMMIT;"
# "BEGIN; SELECT * FROM inventory WHERE inventory_id = 1 FOR UPDATE; COMMIT;"
# "BEGIN; UPDATE rental SET return_date = NOW() WHERE rental_id IN (SELECT rental_id FROM rental ORDER BY rental_date DESC LIMIT 10); COMMIT;"
# "BEGIN; UPDATE payment SET amount = LEAST(amount * 1.01, 999.99) WHERE payment_id IN (SELECT payment_id FROM payment ORDER BY payment_date DESC LIMIT 10); COMMIT;"
# )

# QUERY_COUNT=${#QUERIES[@]}

# echo "rt,server,success,error,query_type" > "$RESULTS_CSV"

# # ============================================================
# # QUERY CLASSIFIER
# # ============================================================

# classify_query() {
#     local sql="${1^^}"
#     if [[ "$sql" == *"JOIN"*"JOIN"*"JOIN"*"JOIN"* ]]; then echo "4-WAY JOIN"
#     elif [[ "$sql" == *"JOIN"*"JOIN"*"JOIN"* ]];       then echo "3-WAY JOIN"
#     elif [[ "$sql" == *"JOIN"*"JOIN"* ]];               then echo "2-WAY JOIN"
#     elif [[ "$sql" == *"JOIN"* ]];                      then echo "JOIN"
#     elif [[ "$sql" == *"BEGIN"* ]];                     then echo "TRANSACTION"
#     elif [[ "$sql" == *"GROUP BY"* || "$sql" == *"ORDER BY"* ]]; then echo "AGGREGATE"
#     else echo "SELECT"
#     fi
# }

# # ============================================================
# # SINGLE REQUEST FUNCTION
# # ============================================================

# do_request() {
#     local req_id=$1
#     local qidx=$(( RANDOM % QUERY_COUNT ))
#     local sql="${QUERIES[$qidx]}"
#     local qtype
#     qtype=$(classify_query "$sql")
#     local payload="{\"sql\":\"${sql//\"/\\\"}\"}"

#     local response
#     response=$(curl -s \
#         --http1.1 \
#         --keepalive-time 30 \
#         --max-time 60 \
#         -H "Content-Type: application/json" \
#         -X POST "$ENDPOINT" \
#         -d "$payload" \
#         -w '|||%{http_code}|%{time_total}')

#     local body="${response%|||*}"
#     local metrics="${response##*|||}"
#     IFS='|' read -r http_code time_total <<< "$metrics"

#     local rt_ms
#     rt_ms=$(awk "BEGIN {print int($time_total * 1000)}")

#     local success="true" error="" server="unknown"

#     if [[ "$http_code" != "200" ]]; then
#         success="false"; error="HTTP_$http_code"
#     fi
#     if [[ "$body" =~ \"serverName\":\"([^\"]+)\" ]]; then
#         server="${BASH_REMATCH[1]}"
#     fi
#     if [[ "$body" =~ \"success\":false ]]; then
#         success="false"
#         if [[ "$body" =~ \"errorMessage\":\"([^\"]+)\" ]]; then
#             error="${BASH_REMATCH[1]}"
#         else
#             error="QUERY_FAILED"
#         fi
#     fi

#     echo "$rt_ms,$server,$success,$error,$qtype"
# }

# export -f do_request classify_query
# export ENDPOINT QUERY_COUNT
# export QUERIES

# # ============================================================
# # HEALTH CHECK
# # ============================================================

# echo "====================================================="
# echo " Stackelberg Load Tester"
# echo "====================================================="
# echo " Target       : $ENDPOINT"
# echo " Total Req    : $TOTAL_REQUESTS"
# echo " Concurrency  : $CONCURRENCY"
# echo "====================================================="

# HEALTH=$(curl -s -o /dev/null -w "%{http_code}" "$HOST/api/health")
# if [[ "$HEALTH" != "200" ]]; then
#     echo "Health check failed (HTTP $HEALTH). Is the server running?"
#     exit 1
# fi

# echo ""
# echo "Running test..."
# START=$(date +%s)

# # Use GNU parallel or xargs to control concurrency properly.
# # Each job is one request — concurrency is controlled by -P, not by bash subprocesses.
# seq 1 "$TOTAL_REQUESTS" | \
#     xargs -P "$CONCURRENCY" -I{} bash -c 'do_request "$@"' _ {} \
#     >> "$RESULTS_CSV"

# END=$(date +%s)
# DURATION=$((END - START))

# echo "Done. Analysing results..."

# # ============================================================
# # ANALYSIS (unchanged from your original)
# # ============================================================

# mapfile -t TIMES < <(
#     awk -F',' 'NR>1 {print $1}' "$RESULTS_CSV" | sort -n
# )

# COUNT=${#TIMES[@]}
# SUM=0
# for t in "${TIMES[@]}"; do ((SUM += t)); done
# AVG=$((SUM / COUNT))
# MIN=${TIMES[0]}
# MAX=${TIMES[$((COUNT-1))]}
# P50=${TIMES[$((COUNT*50/100))]}
# P90=${TIMES[$((COUNT*90/100))]}
# P95=${TIMES[$((COUNT*95/100))]}
# P99=${TIMES[$((COUNT*99/100))]}

# SERVER_STATS=$(awk -F',' '
# NR>1 {
#     total[$2]++
#     if($3=="true") ok[$2]++
#     else err[$2]++
# }
# END {
#     for(s in total)
#         printf "  %-18s : %d req  (ok: %d  err: %d)\n", s, total[s], ok[s]+0, err[s]+0
# }' "$RESULTS_CSV")

# QUERY_STATS=$(awk -F',' '
# NR>1 { q[$5]++; rt[$5]+=$1 }
# END  { for(i in q) printf "  %-16s : %d req  avg %dms\n", i, q[i], rt[i]/q[i] }
# ' "$RESULTS_CSV")

# ERRORS=$(awk -F',' '
# NR>1 && $4 != "" { err[$4]++ }
# END { for(e in err) printf "  %-32s : %d\n", e, err[e] }
# ' "$RESULTS_CSV")

# SUCCESS=$(awk -F',' 'NR>1 && $3=="true"  {c++} END {print c+0}' "$RESULTS_CSV")
# FAIL=$(   awk -F',' 'NR>1 && $3=="false" {c++} END {print c+0}' "$RESULTS_CSV")
# THROUGHPUT=$((COUNT / DURATION))

# {
# echo ""
# echo "================================================"
# echo "  LOAD TEST SUMMARY"
# echo "================================================"
# echo "  Duration          : ${DURATION}s"
# echo "  Total Requests    : $COUNT"
# echo "  Successful        : $SUCCESS"
# echo "  Failed            : $FAIL"
# echo "  Throughput        : ${THROUGHPUT} req/s"
# echo ""
# echo "  -- Response Times ----------------------------"
# printf "  Min               : %sms\n" "$MIN"
# printf "  Avg               : %sms\n" "$AVG"
# printf "  P50 (median)      : %sms\n" "$P50"
# printf "  P90               : %sms\n" "$P90"
# printf "  P95               : %sms\n" "$P95"
# printf "  P99               : %sms\n" "$P99"
# printf "  Max               : %sms\n" "$MAX"
# echo ""
# echo "  -- Per-Server Distribution -------------------"
# echo "$SERVER_STATS"
# echo ""
# echo "  -- Per Query Type ----------------------------"
# echo "$QUERY_STATS"
# echo ""
# echo "  -- Error Breakdown ---------------------------"
# if [[ -z "$ERRORS" ]]; then echo "  (no errors)"; else echo "$ERRORS"; fi
# echo ""
# echo "================================================"
# echo " CSV: $RESULTS_CSV"
# echo "================================================"
# } | tee "$SUMMARY_FILE"