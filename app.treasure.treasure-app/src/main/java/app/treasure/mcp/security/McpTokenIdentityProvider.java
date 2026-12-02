package app.treasure.mcp.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import app.treasure.mcp.domain.McpToken;
import app.treasure.mcp.service.McpTokenService;
import app.treasure.shared.security.Roles;
import io.quarkus.security.AuthenticationFailedException;
import io.quarkus.security.identity.AuthenticationRequestContext;
import io.quarkus.security.identity.IdentityProvider;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Turns a valid MCP token into the identity of its member: the principal is the
 * member's userName, the same name the OIDC login produces, and the role is
 * {@link Roles#ADMIN}: {@link McpTokenService#authenticate} accepts a token
 * only while its member is an admin.
 */
@ApplicationScoped
public class McpTokenIdentityProvider implements IdentityProvider<McpTokenAuthenticationRequest>
{
	private static final Logger LOG = LoggerFactory.getLogger(McpTokenIdentityProvider.class);

	@Inject
	McpTokenService tokenService;

	@Override
	public Class<McpTokenAuthenticationRequest> getRequestType()
	{
		return McpTokenAuthenticationRequest.class;
	}

	@Override
	public Uni<SecurityIdentity> authenticate(McpTokenAuthenticationRequest request,
		AuthenticationRequestContext context)
	{
		// the token lookup is a blocking database call
		return context.runBlocking(() -> identityFor(request.getToken()));
	}

	private SecurityIdentity identityFor(String secret)
	{
		McpToken token = tokenService.authenticate(secret);
		if (token == null)
		{
			LOG.warn("Rejected an MCP request: its token is unknown, revoked, expired or no longer accepted");
			throw new AuthenticationFailedException("Invalid MCP token");
		}
		LOG.debug("MCP request authenticated as {} with token {}", token.getMember().getUserName(), token.id);
		return QuarkusSecurityIdentity.builder()
			.setPrincipal(new QuarkusPrincipal(token.getMember().getUserName()))
			.addRole(Roles.ADMIN)
			.build();
	}
}
