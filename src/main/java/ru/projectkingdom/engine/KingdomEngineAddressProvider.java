package ru.projectkingdom.engine;

import io.grpc.Attributes;
import io.grpc.EquivalentAddressGroup;
import io.grpc.NameResolver;
import io.grpc.NameResolverProvider;
import io.grpc.NameResolverRegistry;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;

/**
 * The resolver of the address of the Kingdom Engine.
 *
 * <p>The mod ships its own copy of the gRPC runtime. In that runtime the
 * resolver of the ordinary host names is not the one that is registered by
 * default, so a channel without an explicit scheme asks the resolver of the
 * local unix sockets and refuses the address of the engine. The bridge
 * therefore names its own resolver and never depends on the resolver that
 * happens to be the default one in the shipped JAR.</p>
 */
public final class KingdomEngineAddressProvider extends NameResolverProvider {

    /** The scheme of the target of the bridge channel. */
    public static final String SCHEME = "kingdom-engine";

    private KingdomEngineAddressProvider() {
    }

    /** The target of the channel of the engine. */
    public static String target(String host, int port) {
        return SCHEME + "://" + host + ":" + port;
    }

    /** Registers the resolver once for the whole runtime of the server. */
    public static synchronized void register() {
        NameResolverRegistry registry = NameResolverRegistry.getDefaultRegistry();
        if (registry.getProviderForScheme(SCHEME) == null) {
            registry.register(new KingdomEngineAddressProvider());
        }
    }

    @Override
    public String getDefaultScheme() {
        return SCHEME;
    }

    @Override
    public int priority() {
        return 5;
    }

    @Override
    protected boolean isAvailable() {
        return true;
    }

    @Override
    public NameResolver newNameResolver(URI targetUri, NameResolver.Args args) {
        String host = targetUri.getHost();
        int port = targetUri.getPort();
        if (host == null || port <= 0) {
            // The target of a channel without a scheme keeps the address in
            // the path: "kingdom-engine:///127.0.0.1:50051".
            String path = targetUri.getPath() == null ? "" : targetUri.getPath();
            if (path.startsWith("/")) path = path.substring(1);
            int colon = path.lastIndexOf(':');
            if (colon <= 0 || colon == path.length() - 1) {
                throw new IllegalArgumentException("Некорректный адрес движка: " + targetUri);
            }
            host = path.substring(0, colon);
            try {
                port = Integer.parseInt(path.substring(colon + 1));
            } catch (NumberFormatException malformed) {
                throw new IllegalArgumentException("Некорректный порт движка: " + targetUri);
            }
        }
        return new Resolver(host, port);
    }

    /** Resolves the address of the engine process and keeps it. */
    private static final class Resolver extends NameResolver {
        private final String host;
        private final int port;

        Resolver(String host, int port) {
            this.host = host;
            this.port = port;
        }

        @Override
        public String getServiceAuthority() {
            return host + ":" + port;
        }

        @Override
        public void start(Listener2 listener) {
            listener.onResult(ResolutionResult.newBuilder()
                    .setAddresses(List.of(new EquivalentAddressGroup(new InetSocketAddress(host, port))))
                    .setAttributes(Attributes.EMPTY)
                    .build());
        }

        @Override
        public void shutdown() {
        }

        @Override
        public void refresh() {
        }
    }
}
