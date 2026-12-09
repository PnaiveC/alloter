package dev.alloter.app

import java.math.BigInteger
import java.time.LocalDate
import kotlin.math.abs

internal fun optimizeSchedule(
    config: TaskConfig,
    today: LocalDate,
    locked: List<Distribution> = emptyList(),
    nodeLimit: Int = 16_000,
    requireFull: Boolean = false
): Schedule {
    require(config.start != null) { "请先绑定活动日期" }
    validateSchedule(config, Schedule(locked), today, locked)?.let { error(it) }

    val players = config.players.filter { it.target > 0 }
    val slots = config.mode.slots
    val base = LongArray(players.size)
    val playerIndices = players.mapIndexed { index, player -> player.id to index }.toMap()
    val fixed = locked.groupBy { it.portion.itemId }
    val supplies = config.items.map { item ->
        val issued = fixed[item.id].orEmpty().filter { it.issuedOn != null }
        val received = Array(slots) { hashSetOf<Int>() }
        for (record in issued) {
            val index = playerIndices.getValue(record.portion.playerId)
            received[record.portion.slot].add(index)
            base[index] += item.weight
        }
        ItemSupply(item, Array(slots) { slot ->
            if (config.expired(slot, today)) IntArray(0) else
                players.indices.filter { it !in received[slot] }.toIntArray()
        }, IntArray(slots) { slot ->
            if (config.expired(slot, today)) 0 else STOCK_PER_SLOT - received[slot].size
        })
    }
    if (requireFull) validateFullAllocation(config, today)?.let { throw IllegalArgumentException(it) }
    val adapted = requireFull && config.players.sumOf { it.target } != config.theoreticalTotal
    val adjusted = if (adapted) config.adaptedTargets() else emptyMap()
    val target = players.map { adjusted[it.id] ?: it.target }.toLongArray()
    val relativeBases = target.map { it.coerceAtLeast(1) }.toLongArray()
    val relativeUnits = if (config.strategy == Strategy.RELATIVE) {
        val divisors = relativeBases.map(BigInteger::valueOf)
        val denominator = divisors.fold(BigInteger.ONE) { common, divisor ->
            common.divide(common.gcd(divisor)).multiply(divisor)
        }
        divisors.map(denominator::divide)
    } else emptyList()
    fun evaluate(totals: LongArray, upper: LongArray = totals): Score =
        score(config.strategy, target, totals, upper, relativeUnits)

    val totals = base.copyOf()
    val perPlayer = Array(supplies.size) { IntArray(players.size) }
    var assignments = supplies.mapIndexed { index, supply ->
        val counts = perPlayer[index]
        val weight = supply.item.weight.toLong()
        val order = compareBy<Int> { abs(target[it] - totals[it] - weight) - abs(target[it] - totals[it]) }
            .thenByDescending { target[it] - totals[it] }.thenBy { counts[it] }
        for (slot in supply.eligible.indices) {
            val chosen = supply.eligible[slot].sortedWith(order).take(supply.capacity[slot])
            for (player in chosen) {
                counts[player]++
                totals[player] += weight
            }
        }
        // Slot-local choices give a feasible maximum count vector. Reconstruct
        // it through the same flow used to validate count vectors in the search.
        supply.match(counts)
    }
    val required = assignments.map { it.size }
    val amount = base.sum() + supplies.indices.sumOf { required[it].toLong() * supplies[it].item.weight }
    val absoluteFloor = abs(amount - target.sum())
    val scoreFloor = aggregateBound(config.strategy, relativeBases, absoluteFloor, relativeUnits)
    var bestScore = evaluate(totals)
    val cells = supplies.indices.flatMap { item ->
        val limits = supplies[item].playerLimits(players.size)
        players.indices.filter { limits[it] != 0 && required[item] != 0 }
            .map { Cell(item, it, limits[it]) }
    }
    val preferred = perPlayer.map { it.copyOf() }
    val end = System.nanoTime() + 500_000_000L
    var nodes = 0
    var capped = false

    fun overBudget(): Boolean {
        if (++nodes > nodeLimit || System.nanoTime() >= end || Thread.currentThread().isInterrupted) {
            capped = true
            return true
        }
        return false
    }

    // Improve the incumbent with interchangeable recipients before exact search.
    // A move is accepted only after the whole-task score and the day's matching agree.
    adjust@ for ((index, supply) in supplies.withIndex()) {
        val counts = preferred[index]
        val limits = supply.playerLimits(players.size)
        val weight = supply.item.weight.toLong()
        for (from in players.indices) {
            if (counts[from] == 0) continue
            for (to in players.indices) {
                if (bestScore <= scoreFloor) break@adjust
                if (nodes >= nodeLimit / 4 || overBudget()) break
                if (from == to || counts[to] == limits[to]) continue
                totals[from] -= weight
                totals[to] += weight
                val candidate = evaluate(totals)
                if (candidate < bestScore) {
                    counts[from]--
                    counts[to]++
                    val matched = supply.match(counts)
                    if (matched.size == required[index]) {
                        assignments = assignments.toMutableList().apply { set(index, matched) }
                        bestScore = candidate
                        if (counts[from] == 0) break
                        continue
                    }
                    counts[from]++
                    counts[to]--
                }
                totals[from] += weight
                totals[to] -= weight
            }
        }
    }

    val canImprove = bestScore > scoreFloor
    if (canImprove && cells.size > 256) {
        capped = true
    } else if (canImprove && required.any { it != 0 }) {
        val remaining = required.toIntArray()
        val available = IntArray(supplies.size)
        val upper = base.copyOf()
        for ((item, player, limit) in cells) {
            available[item] += limit
            upper[player] += limit.toLong() * supplies[item].item.weight
        }
        base.copyInto(totals)

        fun search(depth: Int) {
            if (capped || overBudget()) return
            val bound = maxOf(evaluate(totals, upper), scoreFloor)
            if (bound >= bestScore) return
            if (depth == cells.size) {
                val matched = supplies.mapIndexed { index, supply -> supply.match(perPlayer[index]) }
                if (matched.indices.all { matched[it].size == required[it] }) {
                    assignments = matched
                    bestScore = bound
                }
                return
            }
            val (item, player, limit) = cells[depth]
            val weight = supplies[item].item.weight.toLong()
            available[item] -= limit
            val first = maxOf(0, remaining[item] - available[item])
            val last = minOf(limit, remaining[item])
            val choices = (first..last).sortedBy { abs(it - preferred[item][player]) }
            for (count in choices) {
                val addition = count * weight
                val removedUpper = (limit - count) * weight
                perPlayer[item][player] = count
                remaining[item] -= count
                totals[player] += addition
                upper[player] -= removedUpper
                search(depth + 1)
                totals[player] -= addition
                upper[player] += removedUpper
                remaining[item] += count
                if (capped) break
            }
            available[item] += limit
        }

        search(0)
    }

    if (config.mode == Mode.DAILY) spreadDays(supplies, assignments, base.size, locked, playerIndices)
    val generated = assignments.flatMapIndexed { item, matches ->
        matches.map { (slot, player) -> Distribution(Portion(slot, supplies[item].item.id, players[player].id)) }
    }
    val result = Schedule((locked + generated).sortedWith(compareBy(
        { it.portion.slot }, { it.portion.itemId }, { it.portion.playerId }
    )), capped && bestScore > scoreFloor, adapted)
    validateSchedule(config, result, today, locked)?.let { error(it) }
    if (requireFull) validateFullAllocation(config, today, result)?.let { error(it) }
    return result
}

private data class Cell(val item: Int, val player: Int, val limit: Int)
private data class Match(val slot: Int, val player: Int)

private class ItemSupply(val item: Item, val eligible: Array<IntArray>, val capacity: IntArray) {
    fun playerLimits(size: Int): IntArray = IntArray(size).also { limits ->
        for (slot in eligible.indices) if (capacity[slot] > 0) {
            for (player in eligible[slot]) limits[player]++
        }
    }

    // The source limits each time slot, unit edges enforce uniqueness, and the
    // player-to-sink capacities are either upper bounds or an exact count vector.
    fun match(limits: IntArray): MutableList<Match> {
        val slots = capacity.size
        val source = slots + limits.size
        val sink = source + 1
        val graph = Flow(sink + 1)
        val edges = mutableListOf<Pair<Match, Flow.Edge>>()
        for (slot in capacity.indices) {
            if (capacity[slot] == 0) continue
            graph.add(source, slot, capacity[slot])
            val allowed = eligible[slot].toHashSet()
            for (player in limits.indices) if (limits[player] > 0 && player in allowed) {
                edges.add(Match(slot, player) to graph.add(slot, slots + player, 1))
            }
        }
        for (player in limits.indices) if (limits[player] > 0) graph.add(slots + player, sink, limits[player])
        graph.maximize(source, sink)
        return edges.mapNotNullTo(mutableListOf()) { (match, edge) -> match.takeIf { edge.capacity == 0 } }
    }
}

private class Flow(size: Int) {
    data class Edge(val to: Int, var capacity: Int, val reverse: Int)
    private val graph = Array(size) { mutableListOf<Edge>() }

    fun add(from: Int, to: Int, capacity: Int): Edge {
        val edge = Edge(to, capacity, graph[to].size)
        graph[to].add(Edge(from, 0, graph[from].size))
        graph[from].add(edge)
        return edge
    }

    fun maximize(source: Int, sink: Int) {
        val queue = IntArray(graph.size)
        while (true) {
            val previous = IntArray(graph.size) { -1 }
            val path = arrayOfNulls<Edge>(graph.size)
            var read = 0
            var write = 1
            previous[source] = source
            queue[0] = source
            while (read < write && previous[sink] < 0) {
                val from = queue[read++]
                for (edge in graph[from]) if (edge.capacity > 0 && previous[edge.to] < 0) {
                    previous[edge.to] = from
                    path[edge.to] = edge
                    queue[write++] = edge.to
                }
            }
            if (previous[sink] < 0) return
            var node = sink
            while (node != source) {
                val edge = checkNotNull(path[node])
                edge.capacity--
                graph[node][edge.reverse].capacity++
                node = previous[node]
            }
        }
    }
}

private data class Score(
    val strategy: Strategy,
    val max: Long,
    val absolute: Long,
    val squares: BigInteger,
    val missed: Int,
    val maxRelative: BigInteger,
    val relative: BigInteger
) : Comparable<Score> {
    override fun compareTo(other: Score): Int {
        val primary = when (strategy) {
            Strategy.BALANCED -> 0
            Strategy.OVERALL -> squares.compareTo(other.squares)
            Strategy.EXACT -> missed.compareTo(other.missed)
            Strategy.RELATIVE -> maxRelative.compareTo(other.maxRelative)
        }
        if (primary != 0) return primary
        val secondary = if (strategy == Strategy.RELATIVE) relative.compareTo(other.relative)
        else max.compareTo(other.max)
        return if (secondary != 0) secondary else absolute.compareTo(other.absolute)
    }
}

private fun aggregateBound(
    strategy: Strategy, targets: LongArray, difference: Long, relativeUnits: List<BigInteger>
): Score {
    val people = maxOf(1, targets.size)
    val quotient = difference / people
    val remainder = difference % people
    val max = quotient + if (remainder != 0L) 1 else 0
    val squares = if (strategy == Strategy.OVERALL) {
        BigInteger.valueOf(quotient).pow(2) * BigInteger.valueOf(people - remainder) +
            BigInteger.valueOf(quotient + 1).pow(2) * BigInteger.valueOf(remainder)
    } else BigInteger.ZERO
    var maxRelative = BigInteger.ZERO
    var relative = BigInteger.ZERO
    if (relativeUnits.isNotEmpty() && difference > 0) {
        val denominator = relativeUnits.first() * BigInteger.valueOf(targets.first())
        val totalTarget = BigInteger.valueOf(targets.sum())
        val surplus = BigInteger.valueOf(difference)
        maxRelative = (denominator * surplus + totalTarget - BigInteger.ONE) / totalTarget
        relative = relativeUnits.min() * surplus
    }
    return Score(strategy, max, difference, squares, if (difference == 0L) 0 else 1, maxRelative, relative)
}

private fun score(
    strategy: Strategy, targets: LongArray, totals: LongArray, upper: LongArray, relativeUnits: List<BigInteger>
): Score {
    var max = 0L
    var absolute = 0L
    var squares = BigInteger.ZERO
    var missed = 0
    var maxRelative = BigInteger.ZERO
    var relative = BigInteger.ZERO
    for (i in targets.indices) {
        val target = targets[i]
        val distance = abs(target - target.coerceIn(totals[i], upper[i]))
        max = maxOf(max, distance)
        absolute += distance
        if (strategy == Strategy.OVERALL) {
            val value = BigInteger.valueOf(distance)
            squares += value * value
        }
        if (distance != 0L) missed++
        if (strategy == Strategy.RELATIVE && distance != 0L) {
            val fraction = BigInteger.valueOf(distance) * relativeUnits[i]
            maxRelative = maxOf(maxRelative, fraction)
            relative += fraction
        }
    }
    return Score(strategy, max, absolute, squares, missed, maxRelative, relative)
}

private fun spreadDays(
    supplies: List<ItemSupply>,
    assignments: List<MutableList<Match>>,
    playerCount: Int,
    locked: List<Distribution>,
    playerIndices: Map<Long, Int>
) {
    val byDay = Array(playerCount) { LongArray(DAY_COUNT) }
    val weights = supplies.associate { it.item.id to it.item.weight.toLong() }
    for (record in locked) if (record.issuedOn != null) {
        byDay[playerIndices.getValue(record.portion.playerId)][record.portion.slot] +=
            weights.getValue(record.portion.itemId)
    }
    for ((index, matches) in assignments.withIndex()) {
        for ((slot, player) in matches) byDay[player][slot] += supplies[index].item.weight.toLong()
    }

    fun cost(player: Int): Double {
        val row = byDay[player]
        val total = row.sum()
        var running = 0L
        return row.indices.sumOf { day ->
            running += row[day]
            val error = running.toDouble() * DAY_COUNT - total.toDouble() * (day + 1)
            error * error
        }
    }

    repeat(3) {
        for ((index, matches) in assignments.withIndex()) {
            val supply = supplies[index]
            val weight = supply.item.weight.toLong()
            val occupied = Array(DAY_COUNT) { hashSetOf<Int>() }
            for ((slot, player) in matches) occupied[slot].add(player)
            for (i in matches.indices) for (j in i + 1 until matches.size) {
                val (a, p) = matches[i]
                val (b, q) = matches[j]
                if (a == b || p == q || q in occupied[a] || p in occupied[b] ||
                    q !in supply.eligible[a] || p !in supply.eligible[b]
                ) continue
                val previous = cost(p) + cost(q)
                byDay[p][a] -= weight
                byDay[q][b] -= weight
                byDay[p][b] += weight
                byDay[q][a] += weight
                if (cost(p) + cost(q) < previous) {
                    matches[i] = Match(a, q)
                    matches[j] = Match(b, p)
                    occupied[a].remove(p)
                    occupied[a].add(q)
                    occupied[b].remove(q)
                    occupied[b].add(p)
                } else {
                    byDay[p][a] += weight
                    byDay[q][b] += weight
                    byDay[p][b] -= weight
                    byDay[q][a] -= weight
                }
            }
        }
    }
}
