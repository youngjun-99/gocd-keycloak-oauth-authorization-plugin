package cd.go.authorization.keycloak.e2e

import org.openqa.selenium.By
import org.openqa.selenium.ElementNotInteractableException
import org.openqa.selenium.OutputType
import org.openqa.selenium.StaleElementReferenceException
import org.openqa.selenium.remote.RemoteWebDriver
import org.openqa.selenium.support.ui.ExpectedConditions.elementToBeClickable
import org.openqa.selenium.support.ui.WebDriverWait
import java.time.Duration
import kotlin.io.path.writeBytes

/** A browser with its own, initially empty, cookie jar. */
class Browser(private val driver: RemoteWebDriver) : AutoCloseable {
    private val wait = WebDriverWait(driver, Duration.ofSeconds(60))
        .ignoring(StaleElementReferenceException::class.java, ElementNotInteractableException::class.java)

    val url: String get() = driver.currentUrl.orEmpty()

    /** Read in one go, because elements that are looked up first may be gone when the page is just being replaced. */
    val text: String get() = driver.executeScript("return document.body ? document.body.innerText : ''") as String

    fun open(url: String) = driver.get(url)

    /** Follows the plugin's link on GoCD's login page to Keycloak's login form. */
    fun startLogin() {
        open("${Environment.GOCD_URL}/go/pipelines")
        click(By.cssSelector("a[href*='/plugin/cd.go.authorization.keycloak/login']"))
        waitForUrl("${Environment.KEYCLOAK_URL}/realms/gocd/")
    }

    fun submitCredentials(username: String, password: String) {
        fill(By.id("username"), username)
        fill(By.id("password"), password)
        click(By.id("kc-login"))
    }

    fun login(username: String) {
        startLogin()
        submitCredentials(username, password = username)
        // GoCD sends administrators on to the pipeline wizard when there are no pipelines yet.
        waitForUrl("${Environment.GOCD_URL}/go/pipelines", "${Environment.GOCD_URL}/go/admin/pipelines/create")
    }

    fun fill(locator: By, value: String) {
        val input = wait.until(elementToBeClickable(locator))
        input.clear()
        input.sendKeys(value)
    }

    fun valueOf(locator: By): String = wait.until(elementToBeClickable(locator)).getDomProperty("value").orEmpty()

    fun waitForUrl(vararg prefixes: String) {
        wait.withMessage { "Expected to arrive at ${prefixes.joinToString(" or ")} but was at $url:\n$text" }
            .until { prefixes.any(url::startsWith) }
    }

    fun waitForText(expected: String) {
        wait.withMessage { "Expected `$expected` at $url:\n$text" }.until { expected in text }
    }

    /** Calls GoCD's API with the browser's session. Returns the status, and the body if there is any. */
    fun callApi(path: String): Pair<Int, String> {
        val result = driver.executeAsyncScript(
            // Without X-Requested-With, GoCD's 401 makes the browser ask for a password and the call never returns.
            """
            const done = arguments[arguments.length - 1];
            fetch('/go/api/' + arguments[0], {headers: {Accept: arguments[1], 'X-Requested-With': 'XMLHttpRequest'}})
              .then(async response => done([response.status, await response.text()]), error => done([-1, String(error)]));
            """,
            path,
            GoCdApi.ACCEPT,
        ) as List<*>

        return (result[0] as Long).toInt() to result[1] as String
    }

    fun screenshot(name: String) {
        Environment.REPORTS.resolve("$name.png").writeBytes(driver.getScreenshotAs(OutputType.BYTES))
    }

    override fun close() = driver.quit()

    fun click(locator: By) {
        wait.until {
            driver.findElement(locator).click()
            true
        }
    }
}
