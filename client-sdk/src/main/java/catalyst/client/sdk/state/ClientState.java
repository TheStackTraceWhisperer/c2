package catalyst.client.sdk.state;

import catalyst.client.sdk.interp.InterpolatedEntityState;
import catalyst.domain.character.RaceId;
import catalyst.protocol.lobby.CharacterSummary;
import catalyst.domain.character.ActorAppearance;
import catalyst.protocol.zone.EntityMovementUpdate;
import catalyst.protocol.zone.EntitySpawnRecord;
import catalyst.protocol.zone.ZoneStateDeltaMessage;
import jakarta.inject.Singleton;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

@Getter
@Singleton
public class ClientState {

  private volatile ClientConnectionState connectionState = ClientConnectionState.DISCONNECTED;
  @Setter private volatile long accountId = 0L;
  @Setter private volatile String authToken = "";
  private volatile Long selectedCharacterId = null;
  @Setter private volatile short lastErrorCode = 0;
  private volatile String lastErrorMessage = "";

  // Local Player Coordinates
  @Setter private volatile int currentWorldId = 0;
  @Setter private volatile int currentZoneId = 0;
  @Setter private volatile float x = 0.0f;
  @Setter private volatile float y = 0.0f;
  @Setter private volatile float z = 0.0f;
  @Setter private volatile float yaw = 0.0f;
  @Setter private volatile float pitch = 0.0f;
  @Setter private volatile long lastServerTick = 0L;
  @Setter private volatile long currentLatencyMs = 0L;

  private static final ClientRemoteEntityStore.EntityAdapter<RemoteEntityState> REMOTE_ENTITY_ADAPTER =
      new ClientRemoteEntityStore.EntityAdapter<>() {
        @Override
        public RemoteEntityState onSpawn(EntitySpawnRecord spawn) {
          return new RemoteEntityState(
              spawn.characterId(), spawn.name(), spawn.mainJobId(), spawn.subJobId(), spawn.level(),
              spawn.x(), spawn.y(), spawn.z(),
              spawn.vx(), spawn.vy(), spawn.vz(),
              spawn.yaw(), spawn.pitch(), 0,
              spawn.appearance());
        }

        @Override
        public RemoteEntityState onMove(RemoteEntityState old, EntityMovementUpdate update) {
          return new RemoteEntityState(
              old.characterId(), old.name(), old.mainJobId(), old.subJobId(), old.level(),
              update.x(), update.y(), update.z(),
              update.vx(), update.vy(), update.vz(),
              update.yaw(), update.pitch(), update.moveFlags(),
              old.appearance());
        }

        @Override
        public InterpolatedEntityState toFallbackState(RemoteEntityState raw) {
          return new InterpolatedEntityState(
              raw.x(), raw.y(), raw.z(),
              raw.vx(), raw.vy(), raw.vz(),
              raw.yaw(), raw.pitch(),
              raw.moveFlags(), false);
        }
      };

  @Getter(AccessLevel.NONE)
  private final ClientRemoteEntityStore<RemoteEntityState> remoteEntityStore =
      new ClientRemoteEntityStore<>(REMOTE_ENTITY_ADAPTER);

  private final List<CharacterSummary> characters = new CopyOnWriteArrayList<>();
  private final List<Consumer<ClientState>> stateListeners = new CopyOnWriteArrayList<>();

  public record RemoteEntityState(
    long characterId,
    String name,
    short mainJobId,
    short subJobId,
    int level,
    float x, float y, float z,
    float vx, float vy, float vz,
    float yaw, float pitch,
    int moveFlags,
    ActorAppearance appearance
  ) {
    public RemoteEntityState {
      if (appearance == null) {
        appearance = ActorAppearance.NONE;
      }
    }
  }

  public Map<Long, RemoteEntityState> getRemoteEntities() {
    return remoteEntityStore.remoteEntities();
  }

  public void setConnectionState(ClientConnectionState connectionState) {
    setConnectionState(connectionState, true);
  }

  public void setConnectionState(ClientConnectionState connectionState, boolean notify) {
    this.connectionState = connectionState;
    if (notify) {
      notifyListeners();
    }
  }

  public void setSelectedCharacterId(Long selectedCharacterId) {
    this.selectedCharacterId = selectedCharacterId;
    notifyListeners();
  }

  public void setLastErrorMessage(String lastErrorMessage) {
    setLastErrorMessage(lastErrorMessage, true);
  }

  public void setLastErrorMessage(String lastErrorMessage, boolean notify) {
    this.lastErrorMessage = lastErrorMessage != null ? lastErrorMessage : "";
    if (notify) {
      notifyListeners();
    }
  }

  public List<CharacterSummary> getCharacterList() {
    return characters;
  }

  public ActorAppearance getSelectedCharacterAppearance() {
    Long selectedId = this.selectedCharacterId;
    if (selectedId != null) {
      for (CharacterSummary c : characters) {
        if (c.characterId() == selectedId) {
          return ActorAppearance.forPlayer(c.raceId(), c.faceId(), c.sizeId());
        }
      }
    }
    return ActorAppearance.forPlayer(RaceId.HUME_MALE, 0, 1);
  }

  public void addOrUpdateRemoteEntity(EntitySpawnRecord spawn) {
    remoteEntityStore.applySpawn(spawn, System.currentTimeMillis());
    notifyListeners();
  }

  public void updateRemoteEntityMovement(EntityMovementUpdate update) {
    if (remoteEntityStore.applyMovement(update, System.currentTimeMillis())) {
      notifyListeners();
    }
  }

  public void removeRemoteEntity(long characterId) {
    remoteEntityStore.applyDespawn(characterId);
    notifyListeners();
  }

  public void applyZoneStateDelta(ZoneStateDeltaMessage delta) {
    if (delta == null) {
      return;
    }
    remoteEntityStore.applyDelta(delta, System.currentTimeMillis());
    notifyListeners();
  }

  public InterpolatedEntityState sampleInterpolatedEntity(long characterId, long currentClientTimeMs) {
    return remoteEntityStore.sampleInterpolatedEntity(characterId, currentClientTimeMs);
  }

  public void updateCharacters(List<CharacterSummary> newCharacters) {
    this.characters.clear();
    if (newCharacters != null) {
      this.characters.addAll(newCharacters);
    }
    notifyListeners();
  }

  public void updatePosition(float x, float y, float z, float yaw, float pitch, long serverTick) {
    this.x = x;
    this.y = y;
    this.z = z;
    this.yaw = yaw;
    this.pitch = pitch;
    this.lastServerTick = serverTick;
    notifyListeners();
  }

  public void updatePosition(float x, float y, float z, long serverTick) {
    updatePosition(x, y, z, this.yaw, this.pitch, serverTick);
  }

  public void updateLatency(long latencyMs) {
    this.currentLatencyMs = latencyMs;
    notifyListeners();
  }

  public void onStateChange(Consumer<ClientState> listener) {
    stateListeners.add(listener);
  }

  public void notifyListeners() {
    for (Consumer<ClientState> listener : stateListeners) {
      listener.accept(this);
    }
  }

  public void clearRemoteEntities() {
    remoteEntityStore.clear();
    notifyListeners();
  }

  public void resetZoneSession() {
    this.currentZoneId = 0;
    this.x = 0.0f;
    this.y = 0.0f;
    this.z = 0.0f;
    this.yaw = 0.0f;
    this.pitch = 0.0f;
    this.lastServerTick = 0L;
    remoteEntityStore.clear();
    notifyListeners();
  }

  public void reset() {
    this.connectionState = ClientConnectionState.DISCONNECTED;
    this.accountId = 0L;
    this.authToken = "";
    this.selectedCharacterId = null;
    this.lastErrorCode = 0;
    this.lastErrorMessage = "";
    this.currentWorldId = 0;
    this.currentZoneId = 0;
    this.x = 0.0f;
    this.y = 0.0f;
    this.z = 0.0f;
    this.yaw = 0.0f;
    this.pitch = 0.0f;
    this.lastServerTick = 0L;
    this.currentLatencyMs = 0L;
    this.characters.clear();
    remoteEntityStore.clear();
    notifyListeners();
  }
}