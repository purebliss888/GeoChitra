# GeoChitra

An Android app for capturing photos and videos with details such as date, time, GPS coordinates and a readable address embedded in it.

## Download

Download the latest release from [Releases](https://github.com/purebliss888/GeoChitra/releases) page.

## Permissions

The app request access to:

- **Camera** — take photos and record video.
- **Microphone** — record audio with video.
- **Location** — attach coordinates and look up an address.

You can deny Microphone permissions, then sound will not be recorded. Address lookup may fail when no network connection or geocoding service is unavailable.

## Privacy
This app neither collect any data nor send it to any server.

## Building from source

Clone the repository and open it in Android Studio, or build it with the Gradle wrapper:
```bash
./gradlew assembleDebug
```

On Windows
```cmd
gradlew.bat assembleDebug
```

## Contributing

Contributions are welcome. Open an issue to report a bug or propose a feature, then submit a pull request with a clear description of the changes.

## License

Licensed under the Apache License, Version 2.0. See the LICENSE file in the root directory of the repository for the full license text.

## Support

For bug reports or feature requests, open an issue in this repository. Avoid including private photos, videos, or precise location data.
