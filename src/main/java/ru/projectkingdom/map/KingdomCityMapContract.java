package ru.projectkingdom.map;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Read-only projections and requested actions; no client authority over land. */
public final class KingdomCityMapContract {
    public static final int HAMLET_TARGET_CHUNKS = 64;
    public static final int MAX_SELECTION = 256;
    public enum Land { UNKNOWN, FREE, MUNICIPAL, STATE, PRIVATE }
    public enum Lease { UNKNOWN, NONE, OFFERED, RESERVED, ACTIVE }
    public enum Action { RESERVE, REQUEST_LEASE }
    public record Chunk(String dimension, int x, int z) {
        public Chunk { Objects.requireNonNull(dimension); }
    }
    public record Plot(Chunk chunk, Land land, Lease lease, UUID town, UUID nation,
                       boolean canReserve, boolean canRequestLease, long revision) {}
    public record Settlement(UUID id, String name, String rank, int population,
                             int buildings, int chunks, Set<Chunk> nextExpansion) {
        public Settlement { nextExpansion = Set.copyOf(nextExpansion); }
    }
    public record Request(UUID requestId, Action action, List<Chunk> chunks, long revision) {
        public Request {
            Objects.requireNonNull(requestId); Objects.requireNonNull(action);
            chunks = List.copyOf(chunks);
            if (chunks.isEmpty() || chunks.size() > MAX_SELECTION
                    || Set.copyOf(chunks).size() != chunks.size())
                throw new IllegalArgumentException("Invalid selection");
            for (Chunk chunk : chunks)
                if (!chunk.dimension().equals(chunks.get(0).dimension()))
                    throw new IllegalArgumentException("Mixed dimensions");
        }
    }
    public record Result(UUID requestId, boolean accepted, String message, long revision) {}
    private KingdomCityMapContract() {}
}
