const postcssConfig = {
    plugins: [
        require('@tailwindcss/postcss')],
};

// If we are in production mode, then add cssnano
if (process.env.NODE_ENV === 'production') {
    postcssConfig.plugins.push(
        require('cssnano')({
            // cssnano's default preset, named rather than implied, so a later cssnano
            // cannot change which preset runs.
            preset: require('cssnano/presets/default'),
            // The browsers cssnano may minify for, pinned here: without them, cssnano
            // 10 picks targets of its own, and a later version would move them silently.
            // 'defaults' is what cssnano 8 used.
            browserslist: { query: 'defaults' },
        })
    );
}

module.exports = postcssConfig;
