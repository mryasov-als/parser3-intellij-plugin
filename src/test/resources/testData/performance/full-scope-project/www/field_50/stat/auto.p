@field_238[]
$result[^hash::create[]]
^if(def $form:field_2062){
	$result[^self.field_2859[]]
	^return[$result]
}

$dt[^date::now[]]
^if(def $form:dt){$dt[^date::create[$form:dt]]}

$field_2860[^date::create($dt.year;$dt.month;1)]
$field_2861[^date::create($dt.year;$dt.month;1)]
^while($field_2861.month != 1 && $field_2861.month != 4 && $field_2861.month != 7  && $field_2861.month != 10){^field_2861.roll[month](-1)}
$field_2862[^date::create($dt.year;1;1)]


$result[
	$.month[^field_2797[$field_2860;month]]
	$.field_2785[^field_2797[$field_2861;field_2785]]
	$.year[^field_2797[$field_2862;year]]
]

@field_2797[dt;field_2786]
$result[^table::sql{SELECT * FROM field_2787 WHERE dt = '^dt.sql-string[date]' AND field_2786 = '$field_2786'}]

@field_2859[]
$dt[^date::now[]]
^if(def $form:dt){$dt[^date::create[$form:dt]]}
$field_2863[^date::create($dt.year;$dt.month;1)]
$field_2864[^date::create[$field_2863]]
^field_2864.roll[month](-1)


$result[
	$.field_371[^field_2865[$field_2863]]
	$.field_2866[^field_2865[$field_2864]]
]

@field_2865[dt][locals]
$dt[^date::create[$dt]]

$field_2860[^date::create($dt.year;$dt.month;1)]
$field_2861[^date::create($dt.year;$dt.month;1)]
^while($field_2861.month != 1 && $field_2861.month != 4 && $field_2861.month != 7  && $field_2861.month != 10){^field_2861.roll[month](-1)}
$field_2862[^date::create($dt.year;1;1)]

$result[
	$.month[
		$.dt[^field_2860.sql-string[date]]
		$.field_2786[month]
		$.list[^field_2797[$field_2860;month]]
	]
	$.field_2785[
		$.dt[^field_2861.sql-string[date]]
        $.field_2786[field_2785]
		$.list[^field_2797[$field_2861;field_2785]]
	]
	$.year[
		$.dt[^field_2862.sql-string[date]]
        $.field_2786[year]
		$.list[^field_2797[$field_2862;year]]
	]
]
