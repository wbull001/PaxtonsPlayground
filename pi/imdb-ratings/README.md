# IMDb episode ratings service (runs on the Pi)

The app asks this service for a show's episode ratings by its IMDb id. Once a day (4 AM) the service
downloads IMDb's free public data files and rebuilds its list. IMDb lets you use those files for
personal, non-commercial use.

- Address in the app: `IMDB_RATINGS_API_BASE_URL=https://ratings.paxtonsplayground.com` in `local.properties`
- Port on the Pi: 8095. Only the Pi itself can reach it; the Cloudflare tunnel passes requests to it.
- Data: `~/imdb-ratings/data/ratings.sqlite` on the Pi. It is under 100 MB and rebuilds itself, so it doesn't need a backup.

## Set it up

1. On the Mac, copy the script to the Pi:

   ```
   ssh piboy@piboy.local "mkdir -p ~/imdb-ratings"
   scp ~/Projects/PaxtonsPlayground/pi/imdb-ratings/server.py piboy@piboy.local:~/imdb-ratings/
   ```

2. On the Pi, start it:

   ```
   docker run -d --name imdb-ratings --restart unless-stopped \
     -p 127.0.0.1:8095:8095 \
     -e TZ=America/Phoenix \
     -v ~/imdb-ratings:/app \
     python:3.12-slim python /app/server.py
   ```

3. Watch the first build. It takes a few minutes. Wait for `Ready: … rated episodes`, then press Ctrl+C:

   ```
   docker logs -f imdb-ratings
   ```

4. Test it on the Pi. Breaking Bad should list its seasons:

   ```
   curl -s localhost:8095/health
   curl -s localhost:8095/api/shows/imdb/tt0903747/season-ratings | head -c 300
   ```

5. In Cloudflare, go to Zero Trust → Networks → Tunnels → your tunnel → Public Hostname → Add a public hostname:
   - Subdomain: `ratings`
   - Domain: `paxtonsplayground.com`
   - Service: `HTTP`, URL `localhost:8095`

6. Test it from the Mac: `curl -s https://ratings.paxtonsplayground.com/health`

## Later

- Update the script: copy the new `server.py` over, then run `docker restart imdb-ratings`.
- Force a refresh now: run `docker exec imdb-ratings rm /app/data/ratings.sqlite && docker restart imdb-ratings`. Ratings are unavailable for a few minutes while it rebuilds.
