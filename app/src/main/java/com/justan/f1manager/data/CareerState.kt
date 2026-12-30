package com.justan.f1manager.data

import org.json.JSONArray
import org.json.JSONObject

data class RoundRecord(
    val round: Int,
    val winnerId: String,
    val playerPos: Int,
    val gridPos: Int,
    val overtakes: Int,
    val playerBest: Double,
    val playerTotal: Double,
    val dnf: Boolean,
    val fastestId: String,
    val order: List<String>,
    val points: Map<String, Int>
)

data class LiveBest(
    val practiceBest: Double = -1.0,
    val qualiBest: Double = -1.0,
    val qualiPos: Int = 0,
    val racePos: Int = 0,
    val raceBestLap: Double = -1.0,
    val raceTime: Double = -1.0
)

class CareerState(
    var teamId: String,
    var teammateId: String,
    var seasonYear: Int = 2026,
    var round: Int = 0,
    var devPoints: Int = 0,
    var costCapSpent: Double = 0.0,
    var crashDamageSpent: Double = 0.0,
    var logisticsSpent: Double = 0.0,
    val upgrades: MutableList<String> = mutableListOf(),
    val driverPoints: MutableMap<String, Int> = mutableMapOf(),
    val teamPoints: MutableMap<String, Int> = mutableMapOf(),
    val results: MutableList<RoundRecord> = mutableListOf(),
    val orders: MutableMap<Int, LogisticsOrder> = mutableMapOf(),
    var fatigue: Int = 0,
    var practiceDone: Boolean = false,
    var practiceLapsDone: Int = 0,
    var practiceBest: Double = -1.0,
    var qualiDone: Boolean = false,
    var qualiBest: Double = -1.0,
    var gridPos: Int = 0,
    val grid: MutableList<String> = mutableListOf(),
    var raceDone: Boolean = false,
    var seasonOver: Boolean = false,
    val news: MutableList<String> = mutableListOf()
) {
    val team: Team get() = GameData.teamById[teamId]!!
    val teammate: Driver get() = GameData.driverById[teammateId]!!

    fun playerUpgradeGain(): Double = GameData.playerUpgradeGain(upgrades)

    fun remainingOpsCost(): Double {
        val roundsLeft = (GameData.rounds.size - round).coerceAtLeast(0)
        return roundsLeft * GameData.OPS_COST_PER_RACE_M
    }

    /** Money left under the cost cap that is not already reserved for running the remaining weekends. */
    fun devBudgetAvailable(): Double = GameData.COST_CAP_M - costCapSpent - remainingOpsCost()

    fun logisticsBudget(): Double = GameData.logisticsBudgetM(team)
    fun logisticsRemaining(): Double = logisticsBudget() - logisticsSpent

    fun orderFor(roundIdx: Int): LogisticsOrder? = orders[roundIdx]

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("teamId", teamId)
        o.put("teammateId", teammateId)
        o.put("seasonYear", seasonYear)
        o.put("round", round)
        o.put("devPoints", devPoints)
        o.put("costCapSpent", costCapSpent)
        o.put("crashDamageSpent", crashDamageSpent)
        o.put("logisticsSpent", logisticsSpent)
        o.put("fatigue", fatigue)
        o.put("practiceDone", practiceDone)
        o.put("practiceLapsDone", practiceLapsDone)
        o.put("practiceBest", practiceBest)
        o.put("qualiDone", qualiDone)
        o.put("qualiBest", qualiBest)
        o.put("gridPos", gridPos)
        o.put("raceDone", raceDone)
        o.put("seasonOver", seasonOver)
        o.put("upgrades", JSONArray(upgrades))
        o.put("driverPoints", JSONObject(driverPoints.toMap()))
        o.put("teamPoints", JSONObject(teamPoints.toMap()))
        o.put("news", JSONArray(news))
        o.put("grid", JSONArray(grid))
        val resArr = JSONArray()
        for (r in results) {
            val ro = JSONObject()
            ro.put("round", r.round); ro.put("winnerId", r.winnerId)
            ro.put("playerPos", r.playerPos); ro.put("gridPos", r.gridPos)
            ro.put("overtakes", r.overtakes); ro.put("playerBest", r.playerBest)
            ro.put("playerTotal", r.playerTotal); ro.put("dnf", r.dnf)
            ro.put("fastestId", r.fastestId)
            ro.put("order", JSONArray(r.order))
            ro.put("points", JSONObject(r.points))
            resArr.put(ro)
        }
        o.put("results", resArr)
        val ordObj = JSONObject()
        for ((k, v) in orders) {
            val vo = JSONObject()
            vo.put("round", v.round); vo.put("freightId", v.freightId)
            vo.put("travelId", v.travelId); vo.put("hotelId", v.hotelId)
            vo.put("costM", v.costM)
            ordObj.put(k.toString(), vo)
        }
        o.put("orders", ordObj)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): CareerState {
            val teamId = o.getString("teamId")
            val teammateId = o.getString("teammateId")
            val s = CareerState(teamId, teammateId)
            s.seasonYear = o.optInt("seasonYear", 2026)
            s.round = o.optInt("round", 0)
            s.devPoints = o.optInt("devPoints", 0)
            s.costCapSpent = o.optDouble("costCapSpent", 0.0)
            s.crashDamageSpent = o.optDouble("crashDamageSpent", 0.0)
            s.logisticsSpent = o.optDouble("logisticsSpent", 0.0)
            s.fatigue = o.optInt("fatigue", 0)
            s.practiceDone = o.optBoolean("practiceDone", false)
            s.practiceLapsDone = o.optInt("practiceLapsDone", 0)
            s.practiceBest = o.optDouble("practiceBest", -1.0)
            s.qualiDone = o.optBoolean("qualiDone", false)
            s.qualiBest = o.optDouble("qualiBest", -1.0)
            s.gridPos = o.optInt("gridPos", 0)
            s.raceDone = o.optBoolean("raceDone", false)
            s.seasonOver = o.optBoolean("seasonOver", false)
            o.optJSONArray("upgrades")?.let { a -> for (i in 0 until a.length()) s.upgrades.add(a.getString(i)) }
            o.optJSONObject("driverPoints")?.let { dp ->
                for (k in dp.keys()) s.driverPoints[k] = dp.getInt(k)
            }
            o.optJSONObject("teamPoints")?.let { tp ->
                for (k in tp.keys()) s.teamPoints[k] = tp.getInt(k)
            }
            o.optJSONArray("news")?.let { a -> for (i in 0 until a.length()) s.news.add(a.getString(i)) }
            o.optJSONArray("grid")?.let { a -> for (i in 0 until a.length()) s.grid.add(a.getString(i)) }
            o.optJSONArray("results")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val r = arr.getJSONObject(i)
                    val order = ArrayList<String>()
                    r.optJSONArray("order")?.let { oa -> for (j in 0 until oa.length()) order.add(oa.getString(j)) }
                    val pts = HashMap<String, Int>()
                    r.optJSONObject("points")?.let { po -> for (k in po.keys()) pts[k] = po.getInt(k) }
                    s.results.add(RoundRecord(
                        round = r.getInt("round"), winnerId = r.getString("winnerId"),
                        playerPos = r.getInt("playerPos"), gridPos = r.getInt("gridPos"),
                        overtakes = r.getInt("overtakes"), playerBest = r.getDouble("playerBest"),
                        playerTotal = r.getDouble("playerTotal"), dnf = r.getBoolean("dnf"),
                        fastestId = r.getString("fastestId"), order = order, points = pts
                    ))
                }
            }
            o.optJSONObject("orders")?.let { oo ->
                for (k in oo.keys()) {
                    val v = oo.getJSONObject(k)
                    s.orders[k.toInt()] = LogisticsOrder(
                        round = v.getInt("round"), freightId = v.getString("freightId"),
                        travelId = v.getString("travelId"), hotelId = v.getString("hotelId"),
                        costM = v.getDouble("costM")
                    )
                }
            }
            if (s.driverPoints.isEmpty()) s.initStandings()
            return s
        }
    }

    fun initStandings() {
        driverPoints.clear(); teamPoints.clear()
        for (d in GameData.activeDriverIds(teamId, teammateId)) driverPoints[d] = 0
        for (t in GameData.teams) teamPoints[t.id] = 0
    }

    fun resetWeekend() {
        practiceDone = false; practiceLapsDone = 0; practiceBest = -1.0
        qualiDone = false; qualiBest = -1.0; gridPos = 0; grid.clear()
        raceDone = false
    }
}
