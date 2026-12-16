package catalyst.server.lobby.handler;

import catalyst.protocol.handler.PacketHandler;
import catalyst.domain.character.JobId;
import catalyst.domain.character.NationId;
import catalyst.domain.character.RaceId;
import catalyst.protocol.lobby.CreateCharacterRequest;
import catalyst.protocol.lobby.CreateCharacterResponse;
import catalyst.server.core.SessionContext;
import catalyst.server.auth.TokenClaims;
import catalyst.server.auth.JwtTokenVerifier;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.CharacterRecord;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import catalyst.server.repository.CharacterRepository;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.Optional;

@Slf4j
@Singleton
public class CreateCharacterRequestHandler implements PacketHandler<CreateCharacterRequest> {

  private final JwtTokenVerifier tokenVerifier;
  private final CharacterRepository characterRepository;
  private final ActiveSessionJdbcRepository activeSessionRepository;
  private final VirtualThreadTaskDispatcher dispatcher;

  @Inject
  public CreateCharacterRequestHandler(
    JwtTokenVerifier tokenVerifier,
    CharacterRepository characterRepository,
    ActiveSessionJdbcRepository activeSessionRepository,
    VirtualThreadTaskDispatcher dispatcher) {
    this.tokenVerifier = tokenVerifier;
    this.characterRepository = characterRepository;
    this.activeSessionRepository = activeSessionRepository;
    this.dispatcher = dispatcher;
  }

  @Override
  public void handle(ChannelHandlerContext ctx, CreateCharacterRequest packet) {
    Long sessionId = ctx.channel().attr(SessionContext.SESSION_ID).get();
    if (sessionId == null || sessionId <= 0L) {
      log.error("[LOBBY-SERVER] Security violation: Missing or invalid SessionContext. Terminating connection.");
      ctx.close();
      return;
    }

    dispatcher.dispatch(ctx, () -> {
      log.info("[LOBBY-SERVER] CreateCharacter attempt for Session #{}: name='{}', nation={}, job={}",
        sessionId, packet.name(), packet.nationId(), packet.mainJobId());

      Optional<TokenClaims> claimsOpt = tokenVerifier.verify(packet.authToken());
      if (claimsOpt.isEmpty()) {
        log.warn("[LOBBY-SERVER] Unauthorized create character attempt from Session #{}: invalid token", sessionId);
        ctx.writeAndFlush(new CreateCharacterResponse(false, 0L, "Unauthorized"));
        return;
      }

      TokenClaims claims = claimsOpt.get();
      long accountId = claims.accountId();

      if (!LobbySessionValidator.isSessionAuthorized(activeSessionRepository, sessionId, accountId)) {
        log.warn("[LOBBY-SERVER] Session mismatch for create character attempt: Session #{} vs accountId={}",
          sessionId, accountId);
        ctx.writeAndFlush(new CreateCharacterResponse(false, 0L, "Session mismatch"));
        return;
      }

      String validationError = validateRequest(packet);
      if (validationError != null) {
        log.warn("[LOBBY-SERVER] Invalid CreateCharacterRequest from Session #{}: {}", sessionId, validationError);
        ctx.writeAndFlush(new CreateCharacterResponse(false, 0L, validationError));
        return;
      }

      String trimmedName = packet.name().trim();
      NationStartingLocation spawn = NationStartingLocation.fromNationId(packet.nationId());

      CharacterRecord newRecord = new CharacterRecord(
        accountId,
        0L,
        packet.worldId(),
        trimmedName,
        packet.raceId(),
        packet.gender(),
        packet.faceId(),
        packet.hairId(),
        packet.sizeId(),
        spawn.nationId,
        packet.mainJobId(),
        (short) 1,
        (short) 0,
        (short) 0,
        spawn.zoneId,
        spawn.posX,
        spawn.posY,
        spawn.posZ,
        spawn.rotYaw,
        spawn.rotPitch,
        spawn.zoneId,
        spawn.posX,
        spawn.posY,
        spawn.posZ,
        Instant.now()
      );

      try {
        CharacterRecord saved = characterRepository.save(newRecord);
        log.info("[LOBBY-SERVER] Character created successfully: id={}, name='{}' in Zone #{} ({}, {}, {})",
          saved.characterId(), saved.name(), spawn.zoneId, spawn.posX, spawn.posY, spawn.posZ);
        ctx.writeAndFlush(new CreateCharacterResponse(true, saved.characterId(), ""));
      } catch (Exception e) {
        log.error("[LOBBY-SERVER] Failed to create character '{}': {}", trimmedName, e.getMessage(), e);
        ctx.writeAndFlush(new CreateCharacterResponse(false, 0L, "Character name already taken or invalid"));
      }
    });
  }

  private static String validateRequest(CreateCharacterRequest packet) {
    if (packet.name() == null || packet.name().isBlank()) {
      return "Character name must not be blank";
    }
    String trimmedName = packet.name().trim();
    if (trimmedName.length() < 2 || trimmedName.length() > 32) {
      return "Character name must be between 2 and 32 characters";
    }
    if (packet.worldId() <= 0) {
      return "Invalid worldId";
    }
    if (packet.nationId() < NationId.SAN_D_ORIA || packet.nationId() > NationId.WINDURST) {
      return "Invalid nationId";
    }
    if (packet.raceId() < RaceId.HUME_MALE || packet.raceId() > RaceId.GALKA) {
      return "Invalid raceId";
    }
    if (packet.mainJobId() < JobId.WARRIOR || packet.mainJobId() > JobId.RUNE_FENCER) {
      return "Invalid mainJobId";
    }
    return null;
  }
}