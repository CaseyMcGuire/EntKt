package entkt.testcontainers

import com.github.dockerjava.api.command.CreateContainerCmd
import com.github.dockerjava.api.model.PortBinding
import com.github.dockerjava.api.model.Ports
import org.testcontainers.DockerClientFactory
import org.testcontainers.core.CreateContainerCmdModifier
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Publishes every Testcontainers port on 127.0.0.1 only, so Docker cannot pick a host port
 * that another local process already listens on. Applies only when this JVM reaches
 * containers through IPv4 loopback. Registered through `META-INF/services`.
 */
class LoopbackPortBindingModifier : CreateContainerCmdModifier {
    private companion object {
        const val LOOPBACK_ADDRESS = "127.0.0.1"
    }

    override fun modify(createContainerCmd: CreateContainerCmd): CreateContainerCmd {
        // A remote Docker daemon's loopback address is not reachable from this JVM.
        val containerHost = DockerClientFactory.instance().dockerHostIpAddress()
        if (!isIpv4Loopback(containerHost)) {
            return createContainerCmd
        }
        val hostConfig = createContainerCmd.hostConfig ?: return createContainerCmd
        val publishedPorts = hostConfig.portBindings ?: return createContainerCmd
        hostConfig.withPortBindings(bindToLoopback(publishedPorts))
        return createContainerCmd
    }

    /** True when [host] is an IPv4 loopback address or a name that resolves to one. */
    internal fun isIpv4Loopback(host: String): Boolean {
        val address = try {
            InetAddress.getByName(host)
        } catch (e: UnknownHostException) {
            return false
        }
        return address is Inet4Address && address.isLoopbackAddress
    }

    /** Gives each binding without a host address the loopback address and keeps the others. */
    internal fun bindToLoopback(publishedPorts: Ports): List<PortBinding> {
        val loopbackPortBindings = mutableListOf<PortBinding>()
        for ((exposedPort, hostBindings) in publishedPorts.bindings) {
            for (hostBinding in hostBindings.orEmpty()) {
                var loopbackBinding = hostBinding
                if (hostBinding.hostIp.isNullOrEmpty()) {
                    loopbackBinding = Ports.Binding(LOOPBACK_ADDRESS, hostBinding.hostPortSpec)
                }
                loopbackPortBindings.add(PortBinding(loopbackBinding, exposedPort))
            }
        }
        return loopbackPortBindings
    }
}
