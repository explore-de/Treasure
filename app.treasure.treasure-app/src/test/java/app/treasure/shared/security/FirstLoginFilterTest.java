package app.treasure.shared.security;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.eclipse.microprofile.jwt.JsonWebToken;
import org.junit.jupiter.api.Test;

import app.treasure.member.domain.Member;
import app.treasure.member.service.MemberProvisioningService;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.persistence.PersistenceException;

class FirstLoginFilterTest
{
	@Test
	void shouldReadMemberAgainWhenParallelRequestCreatedItFirst()
	{
		// given
		JsonWebToken token = mock(JsonWebToken.class);
		when(token.getName()).thenReturn("first.login");
		SecurityIdentity identity = mock(SecurityIdentity.class);
		when(identity.getPrincipal()).thenReturn(token);
		MemberProvisioningService provisioning = mock(MemberProvisioningService.class);
		when(provisioning.ensureMember("first.login", token))
			.thenThrow(new PersistenceException("duplicate key value violates unique constraint"))
			.thenReturn(new Member());
		FirstLoginFilter filter = new FirstLoginFilter();
		filter.securityIdentity = identity;
		filter.memberProvisioningService = provisioning;

		// when
		filter.ensureMemberExists();

		// then
		verify(provisioning, times(2)).ensureMember("first.login", token);
	}

	/** A filter for a login as this user, with or without the admin role. */
	private static FirstLoginFilter filterFor(String username, boolean admin, MemberProvisioningService provisioning)
	{
		JsonWebToken token = mock(JsonWebToken.class);
		when(token.getName()).thenReturn(username);
		SecurityIdentity identity = mock(SecurityIdentity.class);
		when(identity.getPrincipal()).thenReturn(token);
		when(identity.hasRole(Roles.ADMIN)).thenReturn(admin);
		FirstLoginFilter filter = new FirstLoginFilter();
		filter.securityIdentity = identity;
		filter.memberProvisioningService = provisioning;
		return filter;
	}

	@Test
	void shouldRecordSignInAsAdminWhenLoginCarriesAdminRole()
	{
		// given
		MemberProvisioningService provisioning = mock(MemberProvisioningService.class);
		when(provisioning.isKnown("signs.in.admin")).thenReturn(true);
		FirstLoginFilter filter = filterFor("signs.in.admin", true, provisioning);

		// when
		filter.ensureMemberExists();

		// then
		verify(provisioning).recordSignIn("signs.in.admin", true);
	}

	@Test
	void shouldRecordSignInWithoutAdminWhenLoginLacksAdminRole()
	{
		// given
		MemberProvisioningService provisioning = mock(MemberProvisioningService.class);
		when(provisioning.isKnown("signs.in.reader")).thenReturn(true);
		FirstLoginFilter filter = filterFor("signs.in.reader", false, provisioning);

		// when
		filter.ensureMemberExists();

		// then
		verify(provisioning).recordSignIn("signs.in.reader", false);
	}

	@Test
	void shouldNotRecordSignInAgainWhenItWasRecordedRecently()
	{
		// given
		MemberProvisioningService provisioning = mock(MemberProvisioningService.class);
		when(provisioning.isKnown("signs.in.often")).thenReturn(true);
		when(provisioning.isSignInRecorded("signs.in.often", true)).thenReturn(true);
		FirstLoginFilter filter = filterFor("signs.in.often", true, provisioning);

		// when
		filter.ensureMemberExists();

		// then
		verify(provisioning, never()).recordSignIn(anyString(), anyBoolean());
	}
}
