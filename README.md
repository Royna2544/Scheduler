# 근무표

월별 근무표 사진을 읽어 내 주간·야간 근무와 함께 일하는 사람을 보여주는 앱입니다. 인식한 이름과 날짜별 근무를 확인하거나 수정한 뒤 저장할 수 있습니다.

[웹 앱 열기](https://royna2544.github.io/Scheduler/)

| 플랫폼 | 소스 및 실행 |
| --- | --- |
| Android | [android 브랜치](https://github.com/Royna2544/Scheduler/tree/android) · Android Studio에서 열거나 `./gradlew :app:assembleDebug` 실행 |
| iOS | [ios 브랜치](https://github.com/Royna2544/Scheduler/tree/ios) · Xcode에서 `Scheduler.xcodeproj` 열기 |
| 웹 / PWA | [web 브랜치](https://github.com/Royna2544/Scheduler/tree/web) · `npm ci` 후 `npm run build` 실행. 정적 사이트는 `dist/`에 생성 |

웹 앱은 이 브라우저에서 사진을 읽고 근무표를 저장합니다. 브라우저 데이터를 삭제하면 저장된 근무표도 지워집니다. 내 일정을 캘린더로 가져오려면 설정에서 `.ics` 파일을 내보내세요. 출근 전 배경 알림은 Android와 iOS 앱에서 설정할 수 있습니다.
