// Bind to the tenant Login flow. BANKING_AUDIENCE is an Auth0 Action secret.
exports.onExecutePostLogin = async (event, api) => {
  const audience = event.secrets.BANKING_AUDIENCE;
  const customerId = event.user.app_metadata?.customer_id;
  if (audience && event.resource_server?.identifier === audience &&
      typeof customerId === "string" && customerId.trim()) {
    api.accessToken.setCustomClaim("customer_id", customerId);
  }
};
