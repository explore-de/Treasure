package app.treasure.mcp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;

import app.treasure.mcp.McpTestSupport;
import app.treasure.mcp.domain.McpToken;
import app.treasure.mcp.service.McpTokenService.IssuedToken;
import app.treasure.member.domain.Member;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

@QuarkusTest
class McpTokenServiceTest extends McpTestSupport
{
	@Test
	void shouldStoreSha256OfSecretWhenTokenIsIssued()
	{
		// given
		IssuedToken issued = memberWithToken("svc-hash");
		try
		{
			// when
			McpToken stored = findToken(issued.token().id);

			// then
			assertEquals(McpTokenService.hash(issued.secret()), stored.getTokenHash());
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnNullWhenSecretLacksTreasurePrefix()
	{
		// given
		String foreignSecret = unique("ghp_github-style");

		// when
		McpToken token = tokenService.authenticate(foreignSecret);

		// then
		assertNull(token);
	}

	@Test
	void shouldRefuseRevokeWhenTokenBelongsToAnotherMember()
	{
		// given
		IssuedToken issued = memberWithToken("svc-owner");
		Member stranger = createTestMember(unique("svc-stranger"));
		try
		{
			// when
			boolean revoked = tokenService.revoke(issued.token().id, stranger);

			// then
			assertFalse(revoked);
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnNullWhenOwnerOfTokenIsDeactivated()
	{
		// given
		IssuedToken issued = adminWithToken("svc-deactivated");
		deactivate(issued.token().getMember().getId());
		try
		{
			// when
			McpToken token = tokenService.authenticate(issued.secret());

			// then
			assertNull(token);
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnNullWhenTokenHasExpired()
	{
		// given
		IssuedToken issued = adminWithToken("svc-expired");
		expireAt(issued, LocalDateTime.now().minusDays(1));
		try
		{
			// when
			McpToken token = tokenService.authenticate(issued.secret());

			// then
			assertNull(token);
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnTokenWhenExpiryIsStillAhead()
	{
		// given
		IssuedToken issued = adminWithToken("svc-expiring");
		expireAt(issued, LocalDateTime.now().plusDays(1));
		try
		{
			// when
			McpToken token = tokenService.authenticate(issued.secret());

			// then
			assertNotNull(token);
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnTokenWhenOwnerIsAdminWhoJustSignedIn()
	{
		// given
		IssuedToken issued = adminWithToken("svc-accepted");
		try
		{
			// when
			McpToken token = tokenService.authenticate(issued.secret());

			// then
			assertNotNull(token);
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnNullWhenOwnerIsNoLongerAdmin()
	{
		// given
		IssuedToken issued = adminWithToken("svc-demoted");
		signedIn(issued.token().getMember().getId(), false, Instant.now());
		try
		{
			// when
			McpToken token = tokenService.authenticate(issued.secret());

			// then
			assertNull(token);
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnNullWhenOwnerLastSignedInBeforeLimit()
	{
		// given
		// the limit is 30 days
		IssuedToken issued = adminWithToken("svc-absent");
		signedIn(issued.token().getMember().getId(), true, Instant.now().minus(31, ChronoUnit.DAYS));
		try
		{
			// when
			McpToken token = tokenService.authenticate(issued.secret());

			// then
			assertNull(token);
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnTokenWhenOwnerLastSignedInWithinLimit()
	{
		// given
		// the limit is 30 days
		IssuedToken issued = adminWithToken("svc-recent");
		signedIn(issued.token().getMember().getId(), true, Instant.now().minus(29, ChronoUnit.DAYS));
		try
		{
			// when
			McpToken token = tokenService.authenticate(issued.secret());

			// then
			assertNotNull(token);
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnNullWhenOwnerNeverSignedIn()
	{
		// given
		IssuedToken issued = adminWithToken("svc-never");
		signedIn(issued.token().getMember().getId(), true, null);
		try
		{
			// when
			McpToken token = tokenService.authenticate(issued.secret());

			// then
			assertNull(token);
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Transactional(TxType.REQUIRES_NEW)
	void deactivate(Long memberId)
	{
		memberRepository.findById(memberId).setActive(false);
	}

	@Transactional(TxType.REQUIRES_NEW)
	McpToken findToken(Long id)
	{
		return tokenRepository.findById(id);
	}
}
