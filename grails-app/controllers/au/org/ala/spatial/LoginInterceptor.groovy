package au.org.ala.spatial

import au.org.ala.web.AuthService
import com.google.common.base.Strings
import grails.converters.JSON
import grails.web.http.HttpHeaders

import javax.servlet.http.HttpServletResponse

class LoginInterceptor {
    static final int STATUS_UNAUTHORISED = 401
    static final int STATUS_FORBIDDEN = 403

    int order = LOWEST_PRECEDENCE

    AuthService authService
    SpatialAuthService spatialAuthService
    SpatialConfig spatialConfig
    def testedKeys = [:]

    LoginInterceptor() {
        match controller: '*'
    }

    boolean before() {
        if (!spatialConfig.security.oidc.enabled && !spatialConfig.security.cas.enabled) {
            return true
        }

        def controller = grailsApplication.getArtefactByLogicalPropertyName("Controller", controllerName)
        Class controllerClass = controller?.clazz
        def method = controllerClass?.getMethod(actionName ?: "index", [] as Class[])

        if (method?.isAnnotationPresent(SkipSecurityCheck)) {
            return true
        }

        //Calculating the required permission.
        def permissionLevel = null
        //Permission on method has the top priority
        if (method?.isAnnotationPresent(RequireLogin.class)) {
            permissionLevel = RequireLogin
        } else if (method?.isAnnotationPresent(RequireAdmin.class)) {
            permissionLevel = RequireAdmin
        }

        if (Objects.isNull(permissionLevel)) {
            if (controllerClass?.isAnnotationPresent(RequireLogin.class)) {
                permissionLevel = RequireLogin
            } else if (controllerClass?.isAnnotationPresent(RequireAdmin.class)) {
                permissionLevel = RequireAdmin
            }
        }

        //Permission check
        def role  // if require a certain level of ROLE
        if (permissionLevel == RequireAdmin) {
            role = spatialConfig.auth.admin_role
        } else if (permissionLevel == RequireLogin) {
            RequireLogin requireAuthentication = method.getAnnotation(RequireLogin.class)
            role = requireAuthentication?.role()
        } else {
            return true
        }

        if (authService.getUserId()) {
            //Check role
            if (!Strings.isNullOrEmpty(role)) {
                if (!spatialAuthService.isAdmin()) {
                    return accessDenied(STATUS_FORBIDDEN, 'Forbidden, require a user with role: ' + role)
                }
            }
            return true
        } else {
            return accessDenied(STATUS_UNAUTHORISED, 'Forbidden, user login required!')
        }
        return true
    }


    boolean after() { true }

    void afterView() {
        // no-op
    }

    boolean accessDenied(status, message) {
        log.debug("Access denied : " + controllerName + "->" + actionName ?: "index")

        if (!request.getHeader("accept")?.toLowerCase()?.contains("application/json")) {
            // ala-auth's loginUrl is ready to use: '<context>/login?path=...' (OIDC, built by the link
            // generator) or the absolute CAS login URL. Grails 6.2's redirect(absolute: false, uri: ...)
            // prepends the context path again ('/ws/ws/login', a 404), and redirect(absolute: true)
            // prepends grails.serverURL, so the Location header is set as is.
            response.status = HttpServletResponse.SC_MOVED_TEMPORARILY
            response.setHeader(HttpHeaders.LOCATION, authService.loginUrl(request))

            return false
        } else {
            Map error = [error: message]
            render error as JSON, status: status
            return false
        }
    }
}
