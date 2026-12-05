package conto.backend.consent

import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.HtmlUtils

/**
 * Bank linking over HTTP.
 * - POST /api/bank/consents: the app asks to link (or renew), gets the bank URL to open in a Custom Tab.
 * - GET /bank/callback: the bank redirects the browser here after MitID.
 *
 * No authentication yet: that arrives with the Android app. Until then, don't expose the backend publicly.
 */
@RestController
class ConsentController(private val consents: ConsentService) {

    @PostMapping("/api/bank/consents")
    fun start(): StartConsentResponse = StartConsentResponse(consents.start())

    @GetMapping("/bank/callback", produces = [MediaType.TEXT_HTML_VALUE])
    fun callback(
        @RequestParam state: String?,
        @RequestParam code: String?,
        @RequestParam error: String?,
        @RequestParam("error_description") errorDescription: String?,
    ): ResponseEntity<String> {
        if (error != null || state == null || code == null) {
            return page(HttpStatus.BAD_REQUEST, "Linking was cancelled", errorDescription ?: error ?: "The bank sent no code.")
        }
        return try {
            val result = consents.complete(state, code)
            page(HttpStatus.OK, "Accounts linked", "${result.linkedAccounts} account(s) linked. You can go back to Conto.")
        } catch (e: InvalidConsentException) {
            page(HttpStatus.BAD_REQUEST, "Linking failed", e.message ?: "")
        }
    }

    // A minimal page for the browser tab. Later this redirects into the Android app with an App Link.
    private fun page(status: HttpStatus, title: String, message: String) = ResponseEntity.status(status).body(
        """<!doctype html><html><head><meta name="viewport" content="width=device-width"><title>Conto</title></head>
           |<body style="font-family:sans-serif;padding:2em"><h1>${HtmlUtils.htmlEscape(title)}</h1>
           |<p>${HtmlUtils.htmlEscape(message)}</p></body></html>""".trimMargin()
    )
}

data class StartConsentResponse(val url: String)
