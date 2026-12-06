package com.hoangluongtran0309.releaseflow.configuration;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.config.annotation.ResourceChainRegistration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.AbstractResourceResolver;
import org.springframework.web.servlet.resource.CssLinkResourceTransformer;
import org.springframework.web.servlet.resource.HttpResource;
import org.springframework.web.servlet.resource.LiteWebJarsResourceResolver;
import org.springframework.web.servlet.resource.ResourceResolverChain;
import org.springframework.web.servlet.resource.ResourceTransformer;
import org.springframework.web.servlet.resource.ResourceTransformerChain;
import org.springframework.web.servlet.resource.ResourceUrlEncodingFilter;
import org.springframework.web.servlet.resource.VersionResourceResolver;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Static assets under content-hashed URLs (#120). Every {@code @{…}} link a page renders to
 * {@code /css/}, {@code /js/}, {@code /svg/}, or {@code /webjars/} names the MD5 of the file's
 * content, such as {@code /css/application-3f2a….css}, and only that URL is cached: for a year,
 * public, and immutable, so a changed file is a new URL. The plain path still answers, with
 * nothing of its own, so Spring Security keeps the {@code no-store} it puts on every page and
 * the API. A page cached before an upgrade names the hash of a file that has since changed:
 * that hash gets the current file with {@code no-store}, so the page never shows unstyled and
 * the old URL never caches the new content. A trailing slash answers as the path without it,
 * as it did before; anything else, such as a hash of no real asset, stays 404.
 *
 * <p>Registered before Spring Boot's own handlers, which then leave these paths alone. No
 * {@code Last-Modified} is sent: a reproducible JAR dates every entry 1980, which could only
 * ever answer {@code 304}.
 */
@Configuration(proxyBeanMethods = false)
@Order(Ordered.HIGHEST_PRECEDENCE)
class StaticAssetConfiguration implements WebMvcConfigurer {

    static final String IMMUTABLE = CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable().getHeaderValue();
    static final String NO_STORE = CacheControl.noStore().getHeaderValue();

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        for (String folder : List.of("css", "js", "svg")) {
            chain(registry, "/" + folder + "/**", "classpath:/static/" + folder + "/");
        }
        chain(registry, "/webjars/**", "classpath:/META-INF/resources/webjars/")
                .addResolver(new LiteWebJarsResourceResolver());
    }

    private static ResourceChainRegistration chain(ResourceHandlerRegistry registry, String pattern, String location) {
        return registry.addResourceHandler(pattern)
                .addResourceLocations(location)
                .setUseLastModified(false)
                .resourceChain(true)
                .addResolver(new HashedAssetResolver())
                .addResolver(new VersionResourceResolver().addContentVersionStrategy("/**"))
                // Spring adds the CSS link transformer itself after the first transformer, where it
                // would replace a stylesheet with one that carries no Cache-Control; named here, it
                // runs inside the one that puts the header back.
                .addTransformer(new KeepCacheControl())
                .addTransformer(new CssLinkResourceTransformer());
    }

    /**
     * Rewrites every {@code @{…}} asset link a page renders to its hashed URL, in the error
     * dispatch as well: a request the security chain refuses, such as a member's 403 or an
     * expired form, never reaches a filter behind it, and its page is rendered only there.
     */
    @Bean
    FilterRegistrationBean<ResourceUrlEncodingFilter> resourceUrlEncodingFilter() {
        FilterRegistrationBean<ResourceUrlEncodingFilter> registration =
                new FilterRegistrationBean<>(new ResourceUrlEncodingFilter());
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ERROR);
        return registration;
    }

    /** Decides the cache of a hashed URL, and answers a stale hash of a real asset. */
    static final class HashedAssetResolver extends AbstractResourceResolver {

        // The hashed form of an asset's own path: its name, "-", 32 lowercase hex digits, its extension.
        private static final Pattern HASHED = Pattern.compile("(.+)-[0-9a-f]{32}(\\.[^./]+)");

        @Override
        protected Resource resolveResourceInternal(HttpServletRequest request, String requestPath,
                                                   List<? extends Resource> locations, ResourceResolverChain chain) {
            Resource resource = chain.resolveResource(request, requestPath, locations);
            Matcher hashed = HASHED.matcher(requestPath);
            if (!hashed.matches()) {
                return resource;
            }
            if (resource != null) {
                return new CachedAsset(resource, IMMUTABLE);
            }
            Resource current = chain.resolveResource(request, hashed.group(1) + hashed.group(2), locations);
            return current == null ? null : new CachedAsset(current, NO_STORE);
        }

        @Override
        protected String resolveUrlPathInternal(String resourceUrlPath, List<? extends Resource> locations,
                                                ResourceResolverChain chain) {
            return chain.resolveUrlPath(resourceUrlPath, locations);
        }
    }

    /** Puts an asset's Cache-Control back on what a later transformer made of it. */
    static final class KeepCacheControl implements ResourceTransformer {

        @Override
        public Resource transform(HttpServletRequest request, Resource resource, ResourceTransformerChain chain)
                throws IOException {
            Resource transformed = chain.transform(request, resource);
            if (resource instanceof CachedAsset cached && !(transformed instanceof CachedAsset)) {
                return new CachedAsset(transformed, cached.cacheControl);
            }
            return transformed;
        }
    }

    /** An asset with the Cache-Control its URL earns, beside any header it already carried. */
    static final class CachedAsset implements HttpResource {

        private final Resource asset;
        private final String cacheControl;

        CachedAsset(Resource asset, String cacheControl) {
            this.asset = asset;
            this.cacheControl = cacheControl;
        }

        @Override
        public HttpHeaders getResponseHeaders() {
            HttpHeaders headers = new HttpHeaders();
            if (asset instanceof HttpResource carried) {
                headers.putAll(carried.getResponseHeaders());
            }
            headers.setCacheControl(cacheControl);
            return headers;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            return asset.getInputStream();
        }

        @Override
        public boolean exists() {
            return asset.exists();
        }

        @Override
        public boolean isReadable() {
            return asset.isReadable();
        }

        @Override
        public boolean isFile() {
            return asset.isFile();
        }

        @Override
        public URL getURL() throws IOException {
            return asset.getURL();
        }

        @Override
        public URI getURI() throws IOException {
            return asset.getURI();
        }

        @Override
        public File getFile() throws IOException {
            return asset.getFile();
        }

        @Override
        public long contentLength() throws IOException {
            return asset.contentLength();
        }

        @Override
        public long lastModified() throws IOException {
            return asset.lastModified();
        }

        @Override
        public Resource createRelative(String relativePath) throws IOException {
            return asset.createRelative(relativePath);
        }

        @Override
        public String getFilename() {
            return asset.getFilename();
        }

        @Override
        public String getDescription() {
            return asset.getDescription();
        }
    }
}
