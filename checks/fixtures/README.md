# Reader fixtures

These are small, lossless HUD crops from the supplied five-run recording. The gameplay area is 1280 by 576 pixels starting at row 72 of the recording. The score strips occupy x 410 through 689 and y 172 through 215 in the complete video. Frame indices start at zero.

| File | Frame | Clock |
| --- | --- | --- |
| 29447.png | 2579 | 0:00 |
| 24512.png | 5293 | 0:00 |
| 23205.png | 8003 | 0:00 |
| 21112.png | 10715 | 0:00 |
| 13132.png | 13435 | 0:00 |
| 16584.png | 4803 | 0:20 |

The synthetic216584.png parser fixture prepends a 2 from frame 2371 to the 16,584 example. The size1000.png and size1001.png fixtures use the size label from frames 5276 and 5288, rescaled to the reader input dimensions. Tests are outside the APK. Training examples and checks come from the same recording and do not establish accuracy on another device.

## V0.19 checks

The V0.18 Smart, Circle and Hybrid recordings use the same score strip coordinates. Each row gives the zero-based source frame.

| File | Recording | Frame | Expected |
| --- | --- | --- | --- |
| score60484.png | Smart | 8185 | 60,484 |
| score62784.png | Circle | 5291 | 62,784 |
| score54896.png | Hybrid | 5235 | 54,896 |
| scoreoccluded.png | Smart | 8183 | Reject a star covering the score |

The time, bonus and combo fixtures contain the center of the normalized 678 × 305 scene from x 190 through 487 and y 56 through 123. They test visible banner cues. The label templates and thresholds were developed using these recordings. The checks are regression tests on known imagery. They do not measure accuracy on independent footage.

## V0.20 checks

The four-run Hybrid 0.19 video supplied these small image regions. Frame numbers are zero-based. The final score strips use the same coordinates as the earlier recordings. The snowman crops are 188 × 77 pixels from the resized 678 × 305 active image.

| File | Frame | Location or visible score |
| --- | ---: | --- |
| final77086.png | 2546 | 77,086 |
| final323550.png | 5504 | 323,550 |
| final19714.png | 11238 | 19,714 |
| snowmanCenter.png | 4831 | x 245, y 36 |
| snowmanRight.png | 4766 | x 426, y 133 |
| snowmanLeft.png | 4904 | x 63, y 133 |
| bonusRight.png | 1657 | x 426, y 133. Single-line bonus |
| comboCenter.png | 10445 | x 245, y 36. Single-line combo |

The 195 × 26 size fixtures use the recorded label region. Frame 4734 (coveredLabel) shows 1,381 cm with a star over the prefix. Frame 4698 (coveredDigits) obscures the number and must be rejected.

The recorded growth test uses the same run 2 label samples and original timestamps as the 0.19 replays with 55 and 25 ms overhead. It starts at the last accepted size before the rapid growth interval and withholds the score channel to exercise size confirmation during visual effects.

## V0.22 entrance checks

The Samsung A57 clip of V0.21 supplied the two 300 × 48 strips in `entranceA57.png`. Both come from the 3.00 s sample at 1046 × 480. The top strip starts at (372, 98) and contains the heading. The bottom strip starts at (372, 332) and contains Start Run. The tests place these strips at the recorded coordinates and simulate other display sizes. The fixture stays outside the APK. A detection in replay cannot confirm touch delivery on hardware.
