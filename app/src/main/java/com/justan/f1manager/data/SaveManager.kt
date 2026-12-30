package com.justan.f1manager.data

import android.content.Context
import org.json.JSONObject

/** Persistence boundary so the controller can be unit tested with an in-memory store. */
interface GameStore {
    fun hasCareer(): Boolean
    fun saveCareer(state: CareerState)
    fun loadCareer(): CareerState?
    fun clearCareer()
    fun loadLiveTeam(): String
    fun saveLiveTeam(id: String)
    fun loadLiveBests(): Map<Int, LiveBest>
    fun saveLiveBests(bests: Map<Int, LiveBest>)
    fun loadSliderHoldMode(): Boolean = false
    fun saveSliderHoldMode(hold: Boolean) {}
}

class SaveManager(context: Context) : GameStore {
    private val prefs = context.applicationContext.getSharedPreferences("f1manager", Context.MODE_PRIVATE)

    override fun hasCareer(): Boolean = prefs.contains("career")

    override fun saveCareer(state: CareerState) {
        prefs.edit().putString("career", state.toJson().toString()).apply()
    }

    override fun loadCareer(): CareerState? {
        val raw = prefs.getString("career", null) ?: return null
        return try {
            CareerState.fromJson(JSONObject(raw))
        } catch (e: Exception) {
            null
        }
    }

    override fun clearCareer() { prefs.edit().remove("career").apply() }

    override fun loadLiveTeam(): String = prefs.getString("live_team", "mercedes") ?: "mercedes"

    override fun saveLiveTeam(id: String) { prefs.edit().putString("live_team", id).apply() }

    override fun loadLiveBests(): Map<Int, LiveBest> {
        val raw = prefs.getString("live_bests", null) ?: return emptyMap()
        return try {
            val o = JSONObject(raw)
            val out = HashMap<Int, LiveBest>()
            for (k in o.keys()) {
                val v = o.getJSONObject(k)
                out[k.toInt()] = LiveBest(
                    practiceBest = v.optDouble("practiceBest", -1.0),
                    qualiBest = v.optDouble("qualiBest", -1.0),
                    qualiPos = v.optInt("qualiPos", 0),
                    racePos = v.optInt("racePos", 0),
                    raceBestLap = v.optDouble("raceBestLap", -1.0),
                    raceTime = v.optDouble("raceTime", -1.0)
                )
            }
            out
        } catch (e: Exception) {
            emptyMap()
        }
    }

    override fun saveLiveBests(bests: Map<Int, LiveBest>) {
        val o = JSONObject()
        for ((k, v) in bests) {
            val vo = JSONObject()
            vo.put("practiceBest", v.practiceBest)
            vo.put("qualiBest", v.qualiBest)
            vo.put("qualiPos", v.qualiPos)
            vo.put("racePos", v.racePos)
            vo.put("raceBestLap", v.raceBestLap)
            vo.put("raceTime", v.raceTime)
            o.put(k.toString(), vo)
        }
        prefs.edit().putString("live_bests", o.toString()).apply()
    }

    override fun loadSliderHoldMode(): Boolean = prefs.getBoolean("slider_hold_mode", false)

    override fun saveSliderHoldMode(hold: Boolean) {
        prefs.edit().putBoolean("slider_hold_mode", hold).apply()
    }
}
