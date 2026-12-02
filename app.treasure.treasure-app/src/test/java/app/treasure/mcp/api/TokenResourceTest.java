package app.treasure.mcp.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import app.treasure.mcp.McpTestSupport;
import app.treasure.mcp.domain.McpToken;
import app.treasure.mcp.service.McpTokenService.IssuedToken;
import app.treasure.shared.security.Roles;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

@QuarkusTest
class TokenResourceTest extends McpTestSupport
{
	private static final String PAGE_USER = "token-page-user";

	@Test
	@TestSecurity(user = PAGE_USER, roles = Roles.ADMIN)
	void shouldListOwnTokenByNameWhenTokenPageIsOpened()
	{
		// given
		String tokenName = unique("Claude on laptop");
		IssuedToken issued = tokenService.issue(createTestMember(PAGE_USER), tokenName, null);
		try
		{
			// when
			Response response = given().when().get("/tokens");

			// then
			response.then().statusCode(200).body(containsString(tokenName));
		}
		finally
		{
			deleteToken(issued);
		}
	}

	@Test
	@TestSecurity(user = "token-creator", roles = Roles.ADMIN)
	void shouldForbidStoringThePageWhenNewKeyIsShown()
	{
		// given
		Long memberId = createTestMember("token-creator").getId();
		String csrfToken = given().when().get("/tokens").then().statusCode(200).extract().cookie("csrf-token");
		try
		{
			// when
			Response response = given()
				.cookie("csrf-token", csrfToken)
				.formParam("csrf-token", csrfToken)
				.formParam("name", unique("Key shown once"))
				.contentType("application/x-www-form-urlencoded; charset=UTF-8")
				.when().post("/tokens");

			// then
			response.then().header("Cache-Control", "no-store");
		}
		finally
		{
			deleteTokensOf(memberId);
		}
	}

	@Test
	@TestSecurity(user = "token-expiry-30", roles = Roles.ADMIN)
	void shouldExpireKeyAfterChosenDaysWhenKeyIsCreatedWithExpiry()
	{
		// given
		Long memberId = createTestMember("token-expiry-30").getId();
		String csrfToken = csrfToken();
		try
		{
			// when
			postKey(csrfToken, unique("Expiring key"), "30");

			// then
			McpToken created = tokensOf(memberId).get(0);
			assertEquals(created.getCreatedAt().plusDays(30), created.getExpiresAt());
		}
		finally
		{
			deleteTokensOf(memberId);
		}
	}

	@Test
	@TestSecurity(user = "token-expiry-none", roles = Roles.ADMIN)
	void shouldStoreNoExpiryWhenKeyIsCreatedWithoutOne()
	{
		// given
		Long memberId = createTestMember("token-expiry-none").getId();
		String csrfToken = csrfToken();
		try
		{
			// when
			postKey(csrfToken, unique("Lasting key"), "");

			// then
			assertNull(tokensOf(memberId).get(0).getExpiresAt());
		}
		finally
		{
			deleteTokensOf(memberId);
		}
	}

	@Test
	@TestSecurity(user = "token-expiry-bad", roles = Roles.ADMIN)
	void shouldCreateNoKeyWhenExpiryIsNotANumberOfDays()
	{
		// given
		Long memberId = createTestMember("token-expiry-bad").getId();
		String csrfToken = csrfToken();
		try
		{
			// when
			postKey(csrfToken, unique("Refused key"), "soon");

			// then
			assertEquals(List.of(), tokensOf(memberId));
		}
		finally
		{
			deleteTokensOf(memberId);
		}
	}

	@Test
	@TestSecurity(user = "token-expired-shown", roles = Roles.ADMIN)
	void shouldMarkKeyAsExpiredWhenListedKeyHasExpired()
	{
		// given
		IssuedToken issued = tokenService.issue(createTestMember("token-expired-shown"), unique("Old key"), null);
		expireAt(issued, LocalDateTime.now().minusDays(1));
		try
		{
			// when
			Response response = given().when().get("/tokens");

			// then
			response.then().statusCode(200).body(containsString("<span class=\"badge badge-unavailable\">Expired</span>"));
		}
		finally
		{
			deleteToken(issued);
		}
	}

	private static String csrfToken()
	{
		return given().when().get("/tokens").then().statusCode(200).extract().cookie("csrf-token");
	}

	/** Submits the create form the way the page does. */
	private static Response postKey(String csrfToken, String name, String expiresInDays)
	{
		return given()
			.redirects().follow(false)
			.cookie("csrf-token", csrfToken)
			.formParam("csrf-token", csrfToken)
			.formParam("name", name)
			.formParam("expiresInDays", expiresInDays)
			.contentType("application/x-www-form-urlencoded; charset=UTF-8")
			.when().post("/tokens");
	}

	@Transactional(TxType.REQUIRES_NEW)
	List<McpToken> tokensOf(Long memberId)
	{
		return tokenRepository.list("member.id", memberId);
	}

	@Transactional(TxType.REQUIRES_NEW)
	void deleteTokensOf(Long memberId)
	{
		tokenRepository.delete("member.id", memberId);
	}

	@Test
	@TestSecurity(user = PAGE_USER)
	void shouldForbidTokenPageWhenUserIsNotAdmin()
	{
		// given
		// a regular user is logged in, see @TestSecurity

		// when
		Response response = given().when().get("/tokens");

		// then
		response.then().statusCode(403);
	}

	@Test
	@TestSecurity(user = PAGE_USER)
	void shouldHideApiKeysLinkWhenUserIsNotAdmin()
	{
		// given
		// a regular user is logged in, see @TestSecurity

		// when
		Response response = given().when().get("/devices");

		// then
		response.then().body(not(containsString("href=\"/tokens\"")));
	}

	@Test
	@TestSecurity(user = PAGE_USER, roles = Roles.ADMIN)
	void shouldShowApiKeysLinkWhenUserIsAdmin()
	{
		// given
		// an admin is logged in, see @TestSecurity

		// when
		Response response = given().when().get("/devices");

		// then
		response.then().body(containsString("href=\"/tokens\""));
	}
}
