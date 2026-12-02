@CLASS
field_1961

@OPTIONS
locals

# Тестовый комментарий
@auto[]

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий

$self.TestType_1976[
	$.field_1977[
		$.name[TestType_1978 TestType_1979]
		$.id[1257]
		$.field_1980(1206)
	]
	$.field_1981[
		$.name[TestType_1978 TestType_1982]
		$.id[1258]
		$.field_1980(1259)
	]
	$.field_1983[
		$.name[TestType_1978 TestType_1984]
		$.id[1260]
		$.field_1980(1261)
	]
	$.field_1985[
		$.name[TestType_1978 TestType_1986]
		$.id[1262]
		$.field_1980(1263)
	]
	$.field_1987[
		$.name[TestType_1978 TestType_1988]
		$.id[1264]
		$.field_1980(1265)
	]
	$.field_1989[
		$.name[TestType_1978 TestType_1990]
		$.id[1266]
		$.field_1980(1267)
	]
	$.field_1991[
		$.name[TestType_1992]
		$.id[1268]
		$.field_1980(1269)
	]
	$.field_1993[
		$.name[TestType_1978 TestType_1994]
		$.id[1270]
		$.field_1980(1271)
	]
]


# Тестовый комментарий
@field_1995[field_1907]
^if(!def $self.TestType_1996){
	$self.TestType_1996[
		^TestType_1976.foreach[field_674;group]{
			$.[$group.id][$field_674]
		}
	]
}
$result[$self.TestType_1996.$field_1907]


# Тестовый комментарий
@field_1997[field_1907]
$result[^field_1995[$field_1907]]
^if(def $result){
	$result[^table::sql{select * from field_1805 where field_674='$result'}]
}


# Тестовый комментарий
@field_1998[field_1907]
$result[^table::sql{
	select
		field_1805.*
	from
		field_1805
	join
		field_1999 on field_1805.field_697 = field_1999.field_2000
	where
		field_1999.field_2001 = '$field_1907' and
		field_2002 = 1272 and
		field_1805.field_2003 = 0
}]


# Тестовый комментарий
@field_2004[field_2005]
$result[^hash::create[$field_2005]]
^result.add[$TestType_1976]

# Тестовый комментарий
@field_2006[]
$result[
	^TestType_1976.foreach[field_674;group]{
		$.$field_674[$group.name]
	}
]


# Тестовый комментарий
@field_2007[]
$result[
	^TestType_1976.foreach[field_674;group]{
		$.[$group.id][$group.name]
	}
]


# Тестовый комментарий
@field_2008[options][field_1196]
$field_1196[^field_2007[]]
$result[^table::create{id	name}]
^field_1196.foreach[id;name]{
	^if(!def $options.field_2009 || $options.field_2009 eq $id){
		^result.append{$id	$name}
	}
}


# Тестовый комментарий
@field_2010[field_2011]
$result[^table::sql{
	select
		field_2001 as id,
		name as name
	from
		field_1999 left join field_1880 on field_2001=field_1879
	where
		field_2000 = '$field_2011' and
		field_2002 = 1272 and
		field_1919 = 'field_1961'
		and field_2003 = 0
}[ $.limit(1) ]]
