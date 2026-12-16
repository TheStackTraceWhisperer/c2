package catalyst.server.lobby.handler;

import catalyst.protocol.handler.PacketHandler;
import catalyst.protocol.lobby.SelectCharacterRequest;
import catalyst.protocol.lobby.SelectCharacterResponse;
import catalyst.server.core.SessionContext;
import catalyst.server.auth.TokenClaims;
import catalyst.server.auth.JwtTokenVerifier;
import catalyst.server.concurrent.VirtualThreadTaskDispatcher;
import catalyst.server.entity.CharacterRecord;
import catalyst.data.world.WorldRecord;
import catalyst.server.protocol.SetSessionCharacterControlMessage;
import catalyst.server.protocol.SetSessionWorldControlMessage;
import catalyst.server.repository.ActiveSessionJdbcRepository;
import catalyst.server.repository.CharacterRepository;
import catalyst.data.world.WorldJdbcRepository;
import io.netty.channel.ChannelHandlerContext;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

@Slf4j
@Singleton
@RequiredArgsConstructor
public class SelectCharacterRequestHandler implements PacketHandler<SelectCharacterRequest> {

  private final JwtTokenVerifier tokenVerifier;
  private final CharacterRepository characterRepository;
  private final WorldJdbcRepository worldRepository;
  private final ActiveSessionJdbcRepository activeSessionRepository;
  private final VirtualThreadTaskDispatcher dispatcher;

  @Override
  public void handle(ChannelHandlerContext ctx, SelectCharacterRequest packet) {
    Long sessionId = ctx.channel().attr(SessionContext.SESSION_ID).get();
    if (sessionId == null || sessionId <= 0L) {
      log.error("[LOBBY-SERVER] Security violation: Missing or invalid SessionContext. Terminating connection.");
      ctx.close();
      return;
    }

    dispatcher.dispatch(ctx, () -> {
      log.info("[LOBBY-SERVER] Character selection for Session #{}: characterId={}", sessionId, packet.characterId());

      Optional<TokenClaims> claimsOpt = tokenVerifier.verify(packet.authToken());
      if (claimsOpt.isEmpty()) {
        log.warn("[LOBBY-SERVER] Unauthorized character selection attempt for Session #{}: invalid token", sessionId);
        ctx.writeAndFlush(new SelectCharacterResponse(false, packet.characterId(), "Unauthorized"));
        return;
      }

      TokenClaims claims = claimsOpt.get();
      if (!LobbySessionValidator.isSessionAuthorized(activeSessionRepository, sessionId, claims.accountId())) {
        log.warn("[LOBBY-SERVER] Session mismatch for select character attempt: Session #{} vs accountId={}",
          sessionId, claims.accountId());
        ctx.writeAndFlush(new SelectCharacterResponse(false, packet.characterId(), "Session mismatch"));
        return;
      }

      Optional<CharacterRecord> characterOpt = characterRepository.findByAccountAndCharacterId(claims.accountId(), packet.characterId());
      if (characterOpt.isEmpty()) {
        log.warn("[LOBBY-SERVER] Character #{} not found for accountId={}", packet.characterId(), claims.accountId());
        ctx.writeAndFlush(new SelectCharacterResponse(false, packet.characterId(), "Character not found"));
        return;
      }

      CharacterRecord character = characterOpt.get();
      int worldId = character.worldId();
      Optional<WorldRecord> worldOpt = worldRepository.findById(worldId);

      if (worldOpt.isEmpty() || worldOpt.get().host() == null || worldOpt.get().host().isBlank()) {
        log.error("[LOBBY-SERVER] Target World #{} for character #{} is not yet online or registered in DB", worldId, character.characterId());
        ctx.writeAndFlush(new SelectCharacterResponse(false, packet.characterId(), "Target world is unavailable"));
        return;
      }

      WorldRecord world = worldOpt.get();

      // Bind selected character in active session table
      activeSessionRepository.updateCharacterId(claims.accountId(), character.characterId());

      ctx.write(new SetSessionCharacterControlMessage(character.characterId()));

      log.info("[LOBBY-SERVER] Binding Session #{} to World #{} ({}:{}) from database",
        sessionId, world.id(), world.host(), world.port());

      ctx.write(new SetSessionWorldControlMessage(world.id(), world.host(), world.port()));
      ctx.writeAndFlush(new SelectCharacterResponse(true, character.characterId(), ""));
    });
  }
}