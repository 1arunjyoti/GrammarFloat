package app.grammarfloat.pro

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.view.Window
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.IntentFilter
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.grammarfloat.pro.api.GrammarRepository
import app.grammarfloat.pro.api.MissingApiKeyException
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import android.text.Editable
import android.text.Selection
import android.text.Spannable
import android.text.TextWatcher
import androidx.core.view.isVisible
import androidx.core.graphics.toColorInt
import androidx.core.content.ContextCompat

class ManualCheckActivity : AppCompatActivity() {

    private val closeWindowReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (intent?.action == ChatHeadService.ACTION_CLOSE_WINDOW) finish()
        }
    }

    private lateinit var grammarRepository: GrammarRepository
    
    private lateinit var etInputText: TextInputEditText
    private lateinit var layoutLoading: LinearLayout
    private lateinit var layoutResult: LinearLayout
    private lateinit var layoutError: LinearLayout
    private lateinit var layoutExplanation: LinearLayout
    private lateinit var layoutToneChips: View
    private lateinit var layoutSmartReplies: View
    private lateinit var layoutSelectionActions: View
    
    private lateinit var tvCorrectedText: app.grammarfloat.pro.ui.SelectionAwareTextView
    private lateinit var tvErrorMessage: TextView
    private lateinit var tvExplanation: TextView
    private lateinit var progressExplanation: ProgressBar
    private lateinit var replyButtons: List<MaterialButton>

    private var currentCorrectedText: String? = null
    private var currentJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_manual_check)
        ContextCompat.registerReceiver(
            this,
            closeWindowReceiver,
            IntentFilter(ChatHeadService.ACTION_CLOSE_WINDOW),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        // The manual checker is launched from the chat head as a floating window.
        window.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.78f).toInt()
        )

        grammarRepository = GrammarRepository(applicationContext)

        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        toolbar.setNavigationOnClickListener {
            finish()
        }

        etInputText = findViewById(R.id.etInputText)
        layoutLoading = findViewById(R.id.layoutLoading)
        layoutResult = findViewById(R.id.layoutResult)
        layoutError = findViewById(R.id.layoutError)
        layoutExplanation = findViewById(R.id.layoutExplanation)
        layoutToneChips = findViewById(R.id.layoutToneChips)
        
        tvCorrectedText = findViewById(R.id.tvCorrectedText)
        tvErrorMessage = findViewById(R.id.tvErrorMessage)
        tvExplanation = findViewById(R.id.tvExplanation)
        progressExplanation = findViewById(R.id.progressExplanation)

        val btnCheckGrammar: MaterialButton = findViewById(R.id.btnCheckGrammar)
        val btnWhy: MaterialButton = findViewById(R.id.btnWhy)
        val btnAdjustTone: MaterialButton = findViewById(R.id.btnAdjustTone)
        val btnCopy: MaterialButton = findViewById(R.id.btnCopy)
        val btnReplace: MaterialButton = findViewById(R.id.btnReplace)
        
        val chipProfessional: Chip = findViewById(R.id.chipProfessional)
        val chipCasual: Chip = findViewById(R.id.chipCasual)
        val chipShorten: Chip = findViewById(R.id.chipShorten)
        val chipExpand: Chip = findViewById(R.id.chipExpand)
        val chipFriendly: Chip = findViewById(R.id.chipFriendly)
        val chipProofread: Chip = findViewById(R.id.chipProofread)
        val chipRewrite: Chip = findViewById(R.id.chipRewrite)
        val chipOldEnglish: Chip = findViewById(R.id.chipOldEnglish)
        val chipSmartReply: Chip = findViewById(R.id.chipSmartReply)
        layoutSmartReplies = findViewById(R.id.layoutSmartReplies)
        layoutSelectionActions = findViewById(R.id.layoutSelectionActions)
        val btnSelectionAll: MaterialButton = findViewById(R.id.btnSelectionAll)
        val btnSelectionCopy: MaterialButton = findViewById(R.id.btnSelectionCopy)
        replyButtons = listOf(
            findViewById(R.id.btnReplyOne), findViewById(R.id.btnReplyTwo), findViewById(R.id.btnReplyThree)
        )

        // Make the EditText scrollable inside the NestedScrollView
        etInputText.setOnTouchListener { view, event ->
            if (view.hasFocus()) {
                view.parent.requestDisallowInterceptTouchEvent(true)
                if (event.action and android.view.MotionEvent.ACTION_MASK == android.view.MotionEvent.ACTION_UP) {
                    view.parent.requestDisallowInterceptTouchEvent(false)
                }
            }
            false
        }

        // Hide result when user types new text
        etInputText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (layoutResult.isVisible || layoutError.isVisible) {
                    layoutResult.visibility = View.GONE
                    layoutError.visibility = View.GONE
                    layoutSelectionActions.visibility = View.GONE
                    currentCorrectedText = null
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnCheckGrammar.setOnClickListener {
            val text = etInputText.text?.toString()?.trim()
            if (text.isNullOrBlank()) {
                Toast.makeText(this, "Please enter some text to check", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            
            // Hide keyboard
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(etInputText.windowToken, 0)
            
            processText(text)
        }

        btnWhy.setOnClickListener { fetchExplanation() }
        btnAdjustTone.setOnClickListener { 
            layoutToneChips.visibility = if (layoutToneChips.isVisible) View.GONE else View.VISIBLE
            btnAdjustTone.icon = getDrawable(
                if (layoutToneChips.isVisible) app.grammarfloat.pro.R.drawable.ic_expand_less
                else app.grammarfloat.pro.R.drawable.ic_expand_more
            )
        }
        
        btnCopy.setOnClickListener {
            val text = currentCorrectedText ?: return@setOnClickListener
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Corrected Text", text))
            Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
        }

        // Show the fallback Copy / Select all row only while text is selected.
        tvCorrectedText.onSelectionChangedListener = { hasSelection ->
            layoutSelectionActions.visibility =
                if (hasSelection) View.VISIBLE else View.GONE
        }

        btnSelectionAll.setOnClickListener {
            val text = tvCorrectedText.text
            if (text is Spannable) {
                Selection.setSelection(text, 0, text.length)
                tvCorrectedText.invalidate()
            }
        }

        btnSelectionCopy.setOnClickListener { copySelectedText() }

        btnReplace.setOnClickListener {
            val text = currentCorrectedText ?: return@setOnClickListener
            etInputText.setText(text)
            etInputText.setSelection(text.length)
            
            // Hide result section
            layoutResult.visibility = View.GONE
            Toast.makeText(this, "Text replaced", Toast.LENGTH_SHORT).show()
        }
        
        chipProfessional.setOnClickListener { processTone("Professional") }
        chipCasual.setOnClickListener { processTone("Casual") }
        chipShorten.setOnClickListener { processTone("Shorten") }
        chipExpand.setOnClickListener { processTone("Expand") }
        chipFriendly.setOnClickListener { processTone("Friendly") }
        chipProofread.setOnClickListener { processTone("Proofread") }
        chipRewrite.setOnClickListener { processTone("Rewrite") }
        chipOldEnglish.setOnClickListener { processTone("old_english") }
        chipSmartReply.setOnClickListener { processSmartReplies() }
        replyButtons.forEach { button ->
            button.setOnClickListener {
                etInputText.setText(button.text)
                etInputText.setSelection(etInputText.text?.length ?: 0)
            }
        }
    }

    private fun showLoading() {
        layoutLoading.visibility = View.VISIBLE
        layoutResult.visibility = View.GONE
        layoutError.visibility = View.GONE
    }

    private fun showResult(original: String, corrected: String) {
        layoutLoading.visibility = View.GONE
        layoutError.visibility = View.GONE
        layoutResult.visibility = View.VISIBLE
        
        val isNightMode = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        tvCorrectedText.text = app.grammarfloat.pro.ui.TextDiffHighlighter.getHighlightedText(original, corrected, isNightMode)
        tvCorrectedText.visibility = View.VISIBLE
        // See OverlayPanelController.showResult: re-apply selection flags after
        // setText so long-press selection is not disabled by the constructor.
        tvCorrectedText.setTextIsSelectable(true)
        tvCorrectedText.isClickable = true
        tvCorrectedText.isLongClickable = true
        layoutSelectionActions.visibility = View.GONE
        layoutSmartReplies.visibility = View.GONE
        layoutExplanation.visibility = View.GONE
        layoutToneChips.visibility = View.GONE
        findViewById<MaterialButton>(R.id.btnAdjustTone).icon =
            getDrawable(R.drawable.ic_expand_more)
    }

    override fun onDestroy() {
        unregisterReceiver(closeWindowReceiver)
        sendBroadcast(Intent(ChatHeadService.ACTION_WINDOW_CLOSED).setPackage(packageName))
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window.decorView.post {
                val location = IntArray(2)
                window.decorView.getLocationOnScreen(location)
                sendBroadcast(Intent(ChatHeadService.ACTION_WINDOW_BOUNDS).apply {
                    setPackage(packageName)
                    putExtra(ChatHeadService.EXTRA_WINDOW_X, location[0])
                    putExtra(ChatHeadService.EXTRA_WINDOW_Y, location[1])
                    putExtra(ChatHeadService.EXTRA_WINDOW_WIDTH, window.decorView.width)
                })
            }
        }
    }


    private fun showError(message: String) {
        layoutLoading.visibility = View.GONE
        layoutResult.visibility = View.GONE
        layoutError.visibility = View.VISIBLE
        tvErrorMessage.text = message
    }

    /**
     * Copies the current text selection, or the whole corrected text when
     * nothing is selected. Used by the custom selection toolbar.
     */
    private fun copySelectedText() {
        val text = tvCorrectedText.text ?: return
        val start = tvCorrectedText.selectionStart
        val end = tvCorrectedText.selectionEnd
        val selected = if (start in 0 until end && end <= text.length) {
            text.subSequence(start, end).toString()
        } else {
            text.toString()
        }
        if (selected.isBlank()) return

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Corrected Text", selected))
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
        layoutSelectionActions.visibility = View.GONE
    }

    private fun processText(originalText: String) {
        currentJob?.cancel()
        showLoading()
        currentJob = lifecycleScope.launch {
            try {
                val correctedText = grammarRepository.checkGrammar(originalText)
                currentCorrectedText = correctedText
                showResult(originalText, correctedText)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.e("ManualCheckActivity", "Failed to check grammar", e)
                if (e is MissingApiKeyException) {
                    showError(e.message ?: "API key missing")
                } else {
                    showError("Error: ${e.message}")
                }
            }
        }
    }

    private fun processTone(tone: String) {
        val originalText = etInputText.text?.toString()?.trim() ?: return
        currentJob?.cancel()
        showLoading()
        currentJob = lifecycleScope.launch {
            try {
                val newText = grammarRepository.adjustTone(originalText, tone)
                currentCorrectedText = newText
                showResult(originalText, newText)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.e("ManualCheckActivity", "Failed to adjust tone", e)
                showError("Error: ${e.message}")
            }
        }
    }

    private fun processSmartReplies() {
        val message = etInputText.text?.toString()?.trim() ?: return
        currentJob?.cancel()
        showLoading()
        currentJob = lifecycleScope.launch {
            try {
                val replies = grammarRepository.generateSmartReplies(message)
                currentCorrectedText = null
                layoutLoading.visibility = View.GONE
                layoutError.visibility = View.GONE
                layoutResult.visibility = View.VISIBLE
                tvCorrectedText.visibility = View.GONE
                layoutSelectionActions.visibility = View.GONE
                layoutSmartReplies.visibility = View.VISIBLE
                replyButtons.zip(replies).forEach { (button, reply) -> button.text = reply }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showError("Error: ${e.message}")
            }
        }
    }

    private fun fetchExplanation() {
        val originalText = etInputText.text?.toString()?.trim() ?: return
        val correctedText = currentCorrectedText ?: return
        
        currentJob?.cancel()
        
        layoutExplanation.visibility = View.VISIBLE
        progressExplanation.visibility = View.VISIBLE
        tvExplanation.visibility = View.GONE
        
        currentJob = lifecycleScope.launch {
            try {
                val explanation = grammarRepository.explainCorrection(originalText, correctedText)
                progressExplanation.visibility = View.GONE
                tvExplanation.visibility = View.VISIBLE
                tvExplanation.text = explanation
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.e("ManualCheckActivity", "Failed to explain correction", e)
                progressExplanation.visibility = View.GONE
                tvExplanation.visibility = View.VISIBLE
                tvExplanation.text = "Error: ${e.message}"
            }
        }
    }
}
