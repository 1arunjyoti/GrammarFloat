package app.grammarfloat.pro

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ExcludedAppsActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var progressBar: ProgressBar
    private lateinit var adapter: AppExclusionAdapter
    private lateinit var btnToggleAll: MaterialButton
    private lateinit var searchLayout: TextInputLayout
    private lateinit var etSearchApps: TextInputEditText
    private lateinit var tvEmptyState: TextView

    private var fullAppList = listOf<AppItem>()
    private var filteredAppList = listOf<AppItem>()

    companion object {
        const val PREFS_NAME = "grammar_float_prefs"
        const val KEY_EXCLUDED_APPS = "excluded_apps"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_excluded_apps)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }

        recyclerView = findViewById(R.id.recyclerView)
        progressBar = findViewById(R.id.progressBar)
        btnToggleAll = findViewById(R.id.btnToggleAll)
        searchLayout = findViewById(R.id.searchLayout)
        etSearchApps = findViewById(R.id.etSearchApps)
        tvEmptyState = findViewById(R.id.tvEmptyState)

        btnToggleAll.setOnClickListener {
            val targetList = if (filteredAppList.isNotEmpty()) filteredAppList else fullAppList
            if (targetList.isEmpty()) return@setOnClickListener

            val allExcluded = targetList.all { it.isExcluded }
            val newState = !allExcluded

            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val currentSet = prefs.getStringSet(KEY_EXCLUDED_APPS, emptySet()) ?: emptySet()
            val newSet = HashSet(currentSet)

            targetList.forEach { appItem ->
                appItem.isExcluded = newState
                if (newState) {
                    newSet.add(appItem.packageName)
                } else {
                    newSet.remove(appItem.packageName)
                }
            }
            prefs.edit().putStringSet(KEY_EXCLUDED_APPS, newSet).apply()

            adapter.notifyDataSetChanged()
            updateToggleAllButton()
        }

        recyclerView.layoutManager = LinearLayoutManager(this)

        adapter = AppExclusionAdapter(emptyList()) { appItem, isExcluded ->
            updateExclusionPreference(appItem.packageName, isExcluded)
            updateToggleAllButton()
        }
        recyclerView.adapter = adapter

        setupSearch()
        loadApps()
    }

    private fun setupSearch() {
        etSearchApps.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterApps(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun filterApps(query: String) {
        val trimmed = query.trim().lowercase()
        filteredAppList = if (trimmed.isEmpty()) {
            fullAppList
        } else {
            fullAppList.filter { app ->
                app.name.lowercase().contains(trimmed) || app.packageName.lowercase().contains(trimmed)
            }
        }

        adapter.updateData(filteredAppList)

        if (filteredAppList.isEmpty()) {
            recyclerView.visibility = View.GONE
            tvEmptyState.visibility = View.VISIBLE
        } else {
            recyclerView.visibility = View.VISIBLE
            tvEmptyState.visibility = View.GONE
        }

        updateToggleAllButton()
    }

    private fun loadApps() {
        progressBar.visibility = View.VISIBLE
        recyclerView.visibility = View.GONE
        searchLayout.visibility = View.GONE
        tvEmptyState.visibility = View.GONE

        lifecycleScope.launch {
            fullAppList = withContext(Dispatchers.IO) {
                val pm = packageManager

                val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val excludedSet = prefs.getStringSet(KEY_EXCLUDED_APPS, emptySet()) ?: emptySet()

                val items = mutableListOf<AppItem>()

                // Package visibility is limited to launcher-visible apps because this
                // activity intentionally does not request QUERY_ALL_PACKAGES.
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val resolvedApps: List<ResolveInfo> = pm.queryIntentActivities(
                    launcherIntent,
                    PackageManager.MATCH_ALL
                )
                val seenPackages = mutableSetOf<String>()

                for (resolveInfo in resolvedApps) {
                    val packageName = resolveInfo.activityInfo.packageName
                    if (packageName == applicationContext.packageName) continue
                    if (!seenPackages.add(packageName)) continue

                    val name = resolveInfo.loadLabel(pm).toString()
                    val icon = resolveInfo.loadIcon(pm)
                    val isExcluded = excludedSet.contains(packageName)
                    items.add(AppItem(name, packageName, icon, isExcluded))
                }

                items.sortBy { it.name.lowercase() }
                items
            }

            filteredAppList = fullAppList
            adapter.updateData(filteredAppList)
            progressBar.visibility = View.GONE
            searchLayout.visibility = View.VISIBLE
            recyclerView.visibility = View.VISIBLE
            btnToggleAll.visibility = View.VISIBLE
            updateToggleAllButton()
        }
    }

    private fun updateExclusionPreference(packageName: String, isExcluded: Boolean) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentSet = prefs.getStringSet(KEY_EXCLUDED_APPS, emptySet()) ?: emptySet()

        val newSet = HashSet(currentSet)
        if (isExcluded) {
            newSet.add(packageName)
        } else {
            newSet.remove(packageName)
        }

        prefs.edit().putStringSet(KEY_EXCLUDED_APPS, newSet).apply()
    }

    private fun updateToggleAllButton() {
        val targetList = if (filteredAppList.isNotEmpty()) filteredAppList else fullAppList
        val allExcluded = targetList.isNotEmpty() && targetList.all { it.isExcluded }
        btnToggleAll.text = if (allExcluded) getString(R.string.include_all) else getString(R.string.exclude_all)
    }
}
