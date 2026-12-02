package app.treasure.mcp.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import app.treasure.mcp.domain.McpToken;
import app.treasure.mcp.repository.McpTokenRepository;
import app.treasure.member.domain.Member;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

/**
 * Issues, checks and revokes the personal API tokens of the MCP endpoint.
 * <p>
 * A token proves only that somebody holds the secret. Whether it is accepted
 * depends on its owner as they are now: active, an admin at their last sign-in,
 * and signed in to the web app within
 * {@code treasure.api-keys.sign-in-max-age}. That last rule is what ends the
 * tokens of someone who can no longer sign in at all, and it bounds how old the
 * stored admin flag can be.
 */
@ApplicationScoped
public class McpTokenService
{
	private static final Logger LOG = LoggerFactory.getLogger(McpTokenService.class);

	/**
	 * Marks Treasure tokens, so a leaked one is easy to recognise in logs and
	 * secret scanners.
	 */
	public static final String TOKEN_PREFIX = "trs_";

	private static final int TOKEN_BYTES = 32;
	private static final int SHOWN_PREFIX_LENGTH = 8;
	/** lastUsedAt is written at most this often, not on every MCP request. */
	private static final Duration LAST_USED_RESOLUTION = Duration.ofMinutes(1);

	private final SecureRandom random = new SecureRandom();

	@Inject
	McpTokenRepository tokenRepository;

	/** How long after its owner's last sign-in a token is still accepted. */
	@ConfigProperty(name = "treasure.api-keys.sign-in-max-age")
	Duration signInMaxAge;

	/**
	 * A freshly issued token; the secret exists only here and is never stored.
	 */
	public record IssuedToken(McpToken token, String secret)
	{
	}

	/**
	 * @param expiresInDays
	 *            how many days from now the token is accepted, or null for one
	 *            that never expires
	 */
	@Transactional
	public IssuedToken issue(Member member, String name, Integer expiresInDays)
	{
		byte[] bytes = new byte[TOKEN_BYTES];
		random.nextBytes(bytes);
		String secret = TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

		McpToken token = new McpToken();
		token.setMember(member);
		token.setName(name.trim());
		token.setTokenHash(hash(secret));
		token.setTokenPrefix(secret.substring(0, SHOWN_PREFIX_LENGTH));
		LocalDateTime now = LocalDateTime.now();
		token.setCreatedAt(now);
		token.setExpiresAt(expiresInDays != null ? now.plusDays(expiresInDays) : null);
		tokenRepository.persist(token);

		LOG.info("Issued MCP token {} '{}' for {}", token.id, token.getName(), member.getUserName());
		return new IssuedToken(token, secret);
	}

	/**
	 * The token the secret belongs to, or null when it is not accepted: unknown
	 * or revoked, expired, or its member is deactivated, is not an admin, or
	 * has not signed in recently enough. Runs during authentication, where no
	 * request context is active yet.
	 */
	@ActivateRequestContext
	@Transactional
	public McpToken authenticate(String secret)
	{
		if (secret == null || !secret.startsWith(TOKEN_PREFIX))
		{
			return null;
		}
		McpToken token = tokenRepository.findByHash(hash(secret));
		if (token == null)
		{
			return null;
		}
		LocalDateTime now = LocalDateTime.now();
		Member owner = token.getMember();
		if (token.isExpiredAt(now))
		{
			LOG.warn("Rejected MCP token {}: it expired at {}", token.id, token.getExpiresAt());
			return null;
		}
		if (!owner.isActive())
		{
			LOG.warn("Rejected MCP token {}: {} is deactivated", token.id, owner.getUserName());
			return null;
		}
		if (!owner.isAdmin())
		{
			// API access is for admins only
			LOG.warn("Rejected MCP token {}: {} is not an admin", token.id, owner.getUserName());
			return null;
		}
		if (!signedInRecently(owner))
		{
			LOG.warn("Rejected MCP token {}: {} last signed in at {}, the limit is {} days", token.id,
				owner.getUserName(), owner.getLastSignInAt(), signInMaxAge.toDays());
			return null;
		}
		if (token.getLastUsedAt() == null || token.getLastUsedAt().isBefore(now.minus(LAST_USED_RESOLUTION)))
		{
			token.setLastUsedAt(now);
		}
		return token;
	}

	/** Whole days a token stays accepted after its owner's last sign-in. */
	public long getSignInMaxAgeDays()
	{
		return signInMaxAge.toDays();
	}

	/**
	 * Whether the member's last sign-in to the web app is within the limit. A
	 * member who never signed in has none.
	 */
	private boolean signedInRecently(Member member)
	{
		Instant lastSignIn = member.getLastSignInAt();
		return lastSignIn != null && lastSignIn.isAfter(Instant.now().minus(signInMaxAge));
	}

	/** Deletes the token when it belongs to the member; false otherwise. */
	@Transactional
	public boolean revoke(Long tokenId, Member owner)
	{
		McpToken token = tokenRepository.findById(tokenId);
		if (token == null || owner == null || !token.getMember().id.equals(owner.id))
		{
			LOG.warn("Refused to revoke MCP token {} for {}", tokenId, owner != null ? owner.getUserName() : null);
			return false;
		}
		tokenRepository.delete(token);
		LOG.info("Revoked MCP token {} '{}' of {}", tokenId, token.getName(), owner.getUserName());
		return true;
	}

	/**
	 * Hex SHA-256 of the secret. Tokens are long random values, so a plain hash
	 * is enough.
	 */
	static String hash(String secret)
	{
		try
		{
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException e)
		{
			throw new IllegalStateException("SHA-256 is not available", e);
		}
	}
}
