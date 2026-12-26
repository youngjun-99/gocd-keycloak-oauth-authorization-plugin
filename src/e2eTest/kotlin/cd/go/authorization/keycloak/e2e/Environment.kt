package cd.go.authorization.keycloak.e2e

import org.openqa.selenium.chrome.ChromeOptions
import org.openqa.selenium.remote.RemoteWebDriver
import org.testcontainers.containers.Container.ExecResult
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.Network
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.images.builder.Transferable
import org.testcontainers.selenium.BrowserWebDriverContainer
import org.testcontainers.utility.DockerImageName
import org.testcontainers.utility.MountableFile
import java.net.URI
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/**
 * GoCD, Keycloak and a browser on one Docker network. The browser has to be in there too: GoCD and the browser both use
 * the configured Keycloak endpoint, so its host name must resolve to Keycloak for either of them.
 */
class Environment : AutoCloseable {
    private val network = Network.newNetwork()

    private val keycloak = GenericContainer("quay.io/keycloak/keycloak:${property("keycloakVersion")}")
        .withNetwork(network)
        .withNetworkAliases("keycloak")
        .withExposedPorts(8080, 9000)
        .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
        .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
        .withEnv("KC_HEALTH_ENABLED", "true")
        .withEnv("GOCD_URL", GOCD_URL)
        .withEnv("ACCESS_TOKEN_LIFESPAN", ACCESS_TOKEN_LIFESPAN.toSeconds().toString())
        .withCopyFileToContainer(MountableFile.forHostPath(Path("gocd/setup-keycloak.sh")), "/tmp/setup.sh")
        .withCommand("start-dev")
        .waitingFor(Wait.forHttp("/health/ready").forPort(9000).withStartupTimeout(Duration.ofMinutes(5)))

    private val gocd = GenericContainer("gocd/gocd-server:v${property("gocdVersion")}")
        .withNetwork(network)
        .withNetworkAliases("gocd")
        .withExposedPorts(8153)
        .withEnv(
            "GOCD_SERVER_JVM_OPTS",
            "-Dgo.security.reauthentication.interval=${REAUTHENTICATION_INTERVAL.toMillis()} " +
                "-Dplugin.cd.go.authorization.keycloak.log.level=debug",
        )
        .withCopyFileToContainer(MountableFile.forHostPath(property("pluginJar"), 0b110_100_100), "/plugins/keycloak.jar")
        .withEnv("GOCD_PLUGIN_INSTALL_keycloak", "file:///plugins/keycloak.jar")
        // admin / admin. Gives the tests an administrator that does not depend on the plugin under test.
        .withCopyToContainer(Transferable.of("admin:0DPiKuNIrrVmD8IUCuw1hQxNqZc=\n"), "/passwords")
        .waitingFor(Wait.forHttp("/go/api/v1/health").withStartupTimeout(Duration.ofMinutes(8)))

    private val chromium = BrowserWebDriverContainer(
        DockerImageName.parse("selenium/standalone-chromium:156.0-20261212")
            .asCompatibleSubstituteFor("selenium/standalone-chrome"),
    ).withNetwork(network)

    lateinit var api: GoCdApi
        private set

    fun start() {
        listOf(keycloak, gocd, chromium).parallelStream().forEach { it.start() }
        api = GoCdApi(URI("http://${gocd.host}:${gocd.getMappedPort(8153)}/go/api/"))
        keycloak.exec("bash", "/tmp/setup.sh")
    }

    fun openBrowser() = Browser(RemoteWebDriver(chromium.seleniumAddress, ChromeOptions()))

    fun kcadm(vararg arguments: String): String =
        keycloak.exec("/opt/keycloak/bin/kcadm.sh", *arguments, "-r", "gocd", "--config", "/tmp/kcadm.config")

    fun pluginLog(): String =
        gocd.exec("cat", "/godata/logs/plugin-cd.go.authorization.keycloak.log")

    override fun close() {
        if (gocd.isRunning) {
            runCatching { REPORTS.resolve("plugin.log").writeText(pluginLog()) }
            REPORTS.resolve("gocd.log").writeText(gocd.logs)
        }
        listOf(chromium, gocd, keycloak).forEach { it.stop() }
        network.close()
    }

    private fun GenericContainer<*>.exec(vararg command: String): String {
        val result: ExecResult = execInContainer(*command)
        check(result.exitCode == 0) { "`${command.joinToString(" ")}` failed: ${result.stdout}\n${result.stderr}" }
        return result.stdout
    }

    companion object {
        const val GOCD_URL = "http://gocd:8153"
        const val KEYCLOAK_URL = "http://keycloak:8080"

        /** Shorter than the token's life span so that sessions are re-authenticated with valid and expired tokens. */
        val REAUTHENTICATION_INTERVAL: Duration = Duration.ofSeconds(3)
        val ACCESS_TOKEN_LIFESPAN: Duration = Duration.ofSeconds(10)

        val REPORTS: Path = Path(property("reports")).createDirectories()

        fun property(name: String): String = checkNotNull(System.getProperty("e2e.$name")) { "Run this with ./gradlew e2eTest" }
    }
}
