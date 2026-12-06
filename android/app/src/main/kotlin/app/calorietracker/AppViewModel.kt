package app.calorietracker

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.calorietracker.core.Core
import app.calorietracker.core.CoreException
import app.calorietracker.core.DailyTargets
import app.calorietracker.core.NewTargets
import app.calorietracker.core.OffFoodView
import app.calorietracker.core.offProductUrl
import app.calorietracker.core.offSearchUrl
import app.calorietracker.core.PlanSettings
import app.calorietracker.core.Profile
import app.calorietracker.ui.describe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** App-level state: what decides the whole screen. */
sealed interface AppState {
    /** [preparingFoods]: importing the bundled food database (first start or after an update). */
    data class Loading(
        val preparingFoods: Boolean = false,
    ) : AppState

    data class Failed(
        val error: CoreException,
    ) : AppState

    /** Onboarding, or editing targets later ([current] is then the targets being replaced). */
    data class SetTargets(
        val profile: Profile?,
        val settings: PlanSettings,
        val current: DailyTargets?,
        val saving: Boolean = false,
        val saveError: CoreException? = null,
    ) : AppState

    /** Targets exist: the normal app, navigated with [AppViewModel.stack]. */
    data object Ready : AppState
}

/** Screens inside the normal app. The last one in the stack is shown. */
sealed interface Screen {
    data object Dashboard : Screen

    /** Search/recents for adding to a meal. [openFoodId] opens the amount sheet for that food right away. */
    data class AddFood(
        val day: LocalDate,
        val mealId: Long,
        val openFoodId: Long? = null,
        val openRecipeId: Long? = null,
    ) : Screen

    /** Create ([recipeId] null) or edit a recipe. */
    data class EditRecipe(
        val recipeId: Long?,
        val prefillName: String = "",
    ) : Screen

    /**
     * Create ([foodId] null) or edit a food. [prefillName] / [prefillBarcode] seed a new food;
     * [copyFromId] starts from a copy of another food (e.g. a USDA one); [draft] from an incomplete
     * Open Food Facts product.
     */
    data class EditFood(
        val foodId: Long?,
        val prefillName: String = "",
        val copyFromId: Long? = null,
        val prefillBarcode: String = "",
        val draft: OffFoodView? = null,
    ) : Screen

    /** Weight log, trend and the adaptive TDEE. */
    data object Weight : Screen

    /** The barcode scanner, for adding to [mealId] on [day]. */
    data class Scan(
        val day: LocalDate,
        val mealId: Long,
    ) : Screen
}

/** What a barcode lookup found. */
sealed interface BarcodeResult {
    /** A saved food (yours, or just saved from Open Food Facts). */
    data class Found(
        val foodId: Long,
    ) : BarcodeResult

    /** Open Food Facts knows it, but values are missing: the user completes it in the editor. */
    data class Incomplete(
        val off: OffFoodView,
    ) : BarcodeResult

    data class Unknown(
        val barcode: String,
    ) : BarcodeResult

    /** Not saved locally, and Open Food Facts couldn't be reached. */
    data class Offline(
        val barcode: String,
    ) : BarcodeResult
}

/** A snackbar to show, optionally with Undo. */
class SnackbarRequest(
    val text: (Context) -> String,
    val undo: (suspend (Core) -> Unit)? = null,
)

class AppViewModel(
    app: Application,
) : AndroidViewModel(app) {
    var state by mutableStateOf<AppState>(AppState.Loading())
        private set

    val stack = mutableStateListOf<Screen>(Screen.Dashboard)

    /** The dashboard's day as days from today, kept here so it survives visiting other screens. */
    var dashboardOffset by mutableIntStateOf(0)

    /** Bumped after every change, so screens showing data reload. */
    var revision by mutableIntStateOf(0)
        private set

    var snackbar by mutableStateOf<SnackbarRequest?>(null)

    private suspend fun core(): Core = (getApplication<CalorieApp>()).core.await()

    fun today(): LocalDate = LocalDate.now()

    /** UI language code ("en", "hu"); set by the activity, which sees the per-app locale. */
    private var language = "en"

    init {
        viewModelScope.launch {
            prepareFoods()
            reload()
        }
    }

    /** Tells the core the UI language, so foods show (and get logged) with names in it. */
    fun setLanguage(lang: String) {
        if (lang == language) return
        language = lang
        viewModelScope.launch {
            runCatching { call { it.setLanguage(lang) } }
            revision++
        }
    }

    /**
     * Imports the bundled USDA foods if this app version carries a different file than the database has.
     * A failure is not fatal: the app works with the user's own foods, and the next start tries again.
     */
    private suspend fun prepareFoods() {
        val assets = getApplication<CalorieApp>().assets
        try {
            val bundled = withContext(Dispatchers.IO) { assets.open("usda/version.txt").bufferedReader().use { it.readText().trim() } }
            call { it.setLanguage(language) }
            if (call { it.usdaVersion() } != bundled) {
                state = AppState.Loading(preparingFoods = true)
                val json = withContext(Dispatchers.IO) { assets.open("usda/foods.json").bufferedReader().use { it.readText() } }
                call { it.importUsda(json, bundled) }
            }
            // Build the search index now, so the first search is instant.
            viewModelScope.launch { runCatching { call { it.warmUp() } } }
        } catch (e: CoreException) {
            snackbar = SnackbarRequest({ ctx -> e.describe(ctx) })
        } catch (_: java.io.IOException) {
            // No bundled file (shouldn't happen in a real build): carry on without it.
        }
    }

    // ---------- core access ----------

    /** Runs [block] on the core off the main thread. Throws [CoreException]. */
    suspend fun <T> call(block: (Core) -> T): T = withContext(Dispatchers.IO) { block(core()) }

    /**
     * Runs a change in the background, then refreshes the data on screen.
     * [done] may return a snackbar (e.g. with Undo). Errors become a snackbar.
     */
    fun change(
        block: (Core) -> Any?,
        done: ((Any?) -> SnackbarRequest?)? = null,
    ) {
        viewModelScope.launch {
            try {
                val result = call(block)
                revision++
                done?.invoke(result)?.let { snackbar = it }
            } catch (e: CoreException) {
                snackbar = SnackbarRequest({ ctx -> e.describe(ctx) })
            }
        }
    }

    // ---------- barcodes and Open Food Facts ----------

    /** Your saved foods first (works offline), then Open Food Facts. A complete OFF product is saved. */
    suspend fun lookupBarcode(barcode: String): BarcodeResult {
        call { it.foodByBarcode(barcode) }?.let { return BarcodeResult.Found(it.id) }
        val json =
            try {
                httpGet(offProductUrl(barcode))
            } catch (e: NetException) {
                return if (e.offline) BarcodeResult.Offline(barcode) else BarcodeResult.Unknown(barcode)
            }
        val off = call { it.readOffProduct(json) } ?: return BarcodeResult.Unknown(barcode)
        if (!off.complete) return BarcodeResult.Incomplete(off)
        val id = call { it.saveOffFood(off.barcode) }
        revision++
        return BarcodeResult.Found(id)
    }

    private val offSearches = ArrayDeque<Long>()

    /** Open Food Facts allows about 10 searches a minute; stay under it. False = wait a bit. */
    fun offSearchAllowed(): Boolean {
        val now = System.currentTimeMillis()
        while (offSearches.isNotEmpty() && now - offSearches.first() > 60_000) offSearches.removeFirst()
        if (offSearches.size >= 8) return false
        offSearches.addLast(now)
        return true
    }

    /** Searches Open Food Facts (only when the user taps the button). Throws [NetException]. */
    suspend fun searchOff(query: String): List<OffFoodView> {
        val json = httpGet(offSearchUrl(query))
        return call { it.readOffSearch(json) }
    }

    /** Saves a complete OFF search result so it can be logged. */
    suspend fun saveOff(off: OffFoodView): Long {
        val id = call { it.saveOffFood(off.barcode) }
        revision++
        return id
    }

    /** Makes screens reload their data (after a change made with [call]). */
    fun refresh() {
        revision++
    }

    /** Called by the snackbar when the user taps Undo. */
    fun undo(request: SnackbarRequest) {
        val action = request.undo ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { action(core()) }
                revision++
            } catch (e: CoreException) {
                snackbar = SnackbarRequest({ ctx -> e.describe(ctx) })
            }
        }
    }

    // ---------- navigation ----------

    fun navigate(screen: Screen) {
        stack.add(screen)
    }

    /** Replaces the current screen (e.g. the scanner by the food editor), so Back skips it. */
    fun replaceTop(screen: Screen) {
        stack[stack.lastIndex] = screen
    }

    /** Returns false if there was nothing to go back to. */
    fun back(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** After creating a food from the add screen: go back there and open its amount sheet. */
    fun foodCreated(foodId: Long) {
        back()
        val top = stack.lastOrNull()
        if (top is Screen.AddFood) stack[stack.lastIndex] = top.copy(openFoodId = foodId)
        revision++
    }

    /** After creating a recipe from the add screen: go back there and open its amount sheet. */
    fun recipeCreated(recipeId: Long) {
        back()
        val top = stack.lastOrNull()
        if (top is Screen.AddFood) stack[stack.lastIndex] = top.copy(openRecipeId = recipeId)
        revision++
    }

    fun clearOpenFood() {
        val top = stack.lastOrNull()
        if (top is Screen.AddFood && (top.openFoodId != null || top.openRecipeId != null)) {
            stack[stack.lastIndex] = top.copy(openFoodId = null, openRecipeId = null)
        }
    }

    // ---------- targets ----------

    /** Shows the app if targets exist for today, otherwise onboarding. */
    fun reload() {
        viewModelScope.launch {
            state =
                try {
                    call { core ->
                        if (core.targetsFor(today().toString()) != null) {
                            AppState.Ready
                        } else {
                            AppState.SetTargets(core.profile(), core.planSettings(), current = null)
                        }
                    }
                } catch (e: CoreException) {
                    AppState.Failed(e)
                }
        }
    }

    fun editTargets() {
        viewModelScope.launch {
            state =
                try {
                    call { core ->
                        AppState.SetTargets(core.profile(), core.planSettings(), core.targetsFor(today().toString()))
                    }
                } catch (e: CoreException) {
                    AppState.Failed(e)
                }
        }
    }

    fun saveTargets(
        profile: Profile,
        settings: PlanSettings,
        targets: NewTargets,
    ) {
        val editing = state as? AppState.SetTargets ?: return
        state = editing.copy(saving = true, saveError = null)
        viewModelScope.launch {
            try {
                call { it.saveTargets(today().toString(), profile, settings, targets) }
                revision++
                reload()
            } catch (e: CoreException) {
                state = editing.copy(saving = false, saveError = e)
            }
        }
    }
}
