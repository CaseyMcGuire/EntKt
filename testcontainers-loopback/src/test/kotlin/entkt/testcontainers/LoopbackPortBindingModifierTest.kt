package entkt.testcontainers

import com.github.dockerjava.api.model.ExposedPort
import com.github.dockerjava.api.model.PortBinding
import com.github.dockerjava.api.model.Ports
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.testcontainers.postgresql.PostgreSQLContainer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoopbackPortBindingModifierTest {
    private val modifier = LoopbackPortBindingModifier()
    private val postgresPort = ExposedPort.tcp(5432)

    private fun bindToLoopback(hostBinding: Ports.Binding): PortBinding {
        val publishedPorts = Ports()
        publishedPorts.bind(postgresPort, hostBinding)
        return modifier.bindToLoopback(publishedPorts).single()
    }

    @Test
    fun `a binding without a host address is published on loopback with a port Docker chooses`() {
        val portBinding = bindToLoopback(Ports.Binding.empty())

        assertEquals(postgresPort, portBinding.exposedPort)
        assertEquals("127.0.0.1", portBinding.binding.hostIp)
        assertEquals(null, portBinding.binding.hostPortSpec)
    }

    @Test
    fun `a binding with a fixed host port keeps that port`() {
        val portBinding = bindToLoopback(Ports.Binding.bindPort(15432))

        assertEquals("127.0.0.1", portBinding.binding.hostIp)
        assertEquals("15432", portBinding.binding.hostPortSpec)
    }

    @Test
    fun `a binding that names a host address is kept`() {
        val portBinding = bindToLoopback(Ports.Binding.bindIp("0.0.0.0"))

        assertEquals("0.0.0.0", portBinding.binding.hostIp)
    }

    @Test
    fun `only an IPv4 loopback host counts as loopback`() {
        assertTrue(modifier.isIpv4Loopback("127.0.0.1"))

        // A remote Docker host, the IPv6 loopback address, and a name that does not resolve.
        assertFalse(modifier.isIpv4Loopback("192.0.2.10"))
        assertFalse(modifier.isIpv4Loopback("::1"))
        assertFalse(modifier.isIpv4Loopback("docker.invalid"))
    }

    @Test
    fun `a container reached through loopback publishes its port on loopback only`() {
        val container = PostgreSQLContainer("postgres:16-alpine")
        container.start()
        try {
            assumeTrue(modifier.isIpv4Loopback(container.host), "containers are not reached through IPv4 loopback here")

            val publishedAddresses = mutableSetOf<String>()
            for (hostBindings in container.containerInfo.networkSettings.ports.bindings.values) {
                for (hostBinding in hostBindings.orEmpty()) {
                    publishedAddresses.add(hostBinding.hostIp)
                }
            }

            assertEquals(setOf("127.0.0.1"), publishedAddresses)
        } finally {
            container.stop()
        }
    }
}
