package app.treasure.mcp;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

import app.treasure.device.domain.Device;
import app.treasure.device.repository.DeviceHistoryRepository;
import app.treasure.device.repository.DeviceRepository;
import app.treasure.mcp.repository.McpTokenRepository;
import app.treasure.mcp.service.McpTokenService;
import app.treasure.mcp.service.McpTokenService.IssuedToken;
import app.treasure.member.domain.Member;
import app.treasure.shared.BaseMemberTest;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

/**
 * Members, tokens and devices for the MCP tests; each call uses fresh, unique
 * values.
 */
public abstract class McpTestSupport extends BaseMemberTest
{
	@Inject
	protected McpTokenService tokenService;

	@Inject
	protected McpTokenRepository tokenRepository;

	@Inject
	protected DeviceRepository deviceRepository;

	@Inject
	protected DeviceHistoryRepository deviceHistoryRepository;

	protected static String unique(String prefix)
	{
		return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
	}

	/**
	 * A member with a unique username who signed in just now without the admin
	 * role, and a token for them.
	 */
	protected IssuedToken memberWithToken(String usernamePrefix)
	{
		Member member = createTestMember(unique(usernamePrefix));
		signedIn(member.getId(), false, Instant.now());
		return tokenService.issue(member, "test token", null);
	}

	/**
	 * Like {@link #memberWithToken}, but the member signed in as an admin, so
	 * the token is accepted.
	 */
	protected IssuedToken adminWithToken(String usernamePrefix)
	{
		Member member = createTestMember(unique(usernamePrefix));
		signedIn(member.getId(), true, Instant.now());
		return tokenService.issue(member, "test token", null);
	}

	/**
	 * Stores what a sign-in leaves on a member: whether it carried the admin
	 * role and when it happened, or null for a member who never signed in.
	 */
	@Transactional(TxType.REQUIRES_NEW)
	protected void signedIn(Long memberId, boolean admin, Instant lastSignInAt)
	{
		Member member = memberRepository.findById(memberId);
		member.setAdmin(admin);
		member.setLastSignInAt(lastSignInAt);
	}

	/** Moves a token's expiry, to a past time for a token that has expired. */
	@Transactional(TxType.REQUIRES_NEW)
	protected void expireAt(IssuedToken issued, LocalDateTime expiresAt)
	{
		tokenRepository.findById(issued.token().id).setExpiresAt(expiresAt);
	}

	@Transactional(TxType.REQUIRES_NEW)
	protected Long createFreeDevice(String name, String serialNumber)
	{
		Device device = new Device();
		device.setDeviceName(name);
		device.setDeviceSerialNumber(serialNumber);
		deviceRepository.persist(device);
		return device.id;
	}

	@Transactional(TxType.REQUIRES_NEW)
	protected Device findDevice(Long id)
	{
		Device device = deviceRepository.findById(id);
		if (device.getAssignedTo() != null)
		{
			device.getAssignedTo().getUserName();
		}
		return device;
	}

	@Transactional(TxType.REQUIRES_NEW)
	protected void deleteDevice(Long id)
	{
		deviceHistoryRepository.delete("device.id = ?1", id);
		deviceRepository.deleteById(id);
	}

	@Transactional(TxType.REQUIRES_NEW)
	protected void deleteToken(IssuedToken issued)
	{
		tokenRepository.deleteById(issued.token().id);
	}
}
