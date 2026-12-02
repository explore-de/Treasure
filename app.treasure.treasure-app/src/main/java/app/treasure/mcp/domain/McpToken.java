package app.treasure.mcp.domain;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import app.treasure.member.domain.Member;
import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.ManyToOne;

/**
 * A personal API token for the MCP endpoint. Only the SHA-256 hash is stored;
 * the token acts as its member, as an admin for as long as the member is one.
 */
@Entity
public class McpToken extends PanacheEntity
{
	private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

	@ManyToOne(optional = false)
	private Member member;

	@Column(nullable = false, length = 100)
	private String name;

	@Column(nullable = false, unique = true, length = 64)
	private String tokenHash;

	/**
	 * The first characters of the token, so its owner can recognise it in the
	 * list.
	 */
	@Column(nullable = false, length = 16)
	private String tokenPrefix;

	@Column(nullable = false)
	private LocalDateTime createdAt;

	private LocalDateTime lastUsedAt;

	/** From when the token is refused; null for a token that never expires. */
	private LocalDateTime expiresAt;

	public Member getMember()
	{
		return member;
	}

	public void setMember(Member member)
	{
		this.member = member;
	}

	public String getName()
	{
		return name;
	}

	public void setName(String name)
	{
		this.name = name;
	}

	public String getTokenHash()
	{
		return tokenHash;
	}

	public void setTokenHash(String tokenHash)
	{
		this.tokenHash = tokenHash;
	}

	public String getTokenPrefix()
	{
		return tokenPrefix;
	}

	public void setTokenPrefix(String tokenPrefix)
	{
		this.tokenPrefix = tokenPrefix;
	}

	public LocalDateTime getCreatedAt()
	{
		return createdAt;
	}

	public void setCreatedAt(LocalDateTime createdAt)
	{
		this.createdAt = createdAt;
	}

	public LocalDateTime getLastUsedAt()
	{
		return lastUsedAt;
	}

	public void setLastUsedAt(LocalDateTime lastUsedAt)
	{
		this.lastUsedAt = lastUsedAt;
	}

	public LocalDateTime getExpiresAt()
	{
		return expiresAt;
	}

	public void setExpiresAt(LocalDateTime expiresAt)
	{
		this.expiresAt = expiresAt;
	}

	/** Whether the expiry, if there is one, has been reached at that time. */
	public boolean isExpiredAt(LocalDateTime time)
	{
		return expiresAt != null && !time.isBefore(expiresAt);
	}

	/** For the list of keys: whether the token has expired by now. */
	public boolean isExpired()
	{
		return isExpiredAt(LocalDateTime.now());
	}

	public String getFormattedCreatedAt()
	{
		return createdAt != null ? createdAt.format(FORMAT) : "";
	}

	public String getFormattedExpiresAt()
	{
		return expiresAt != null ? expiresAt.format(FORMAT) : "";
	}

	public String getFormattedLastUsedAt()
	{
		return lastUsedAt != null ? lastUsedAt.format(FORMAT) : "never";
	}
}
